package netsec

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/url"
	"strings"
	"time"
)

var (
	ErrDisallowedScheme = errors.New("disallowed URL scheme (only http and https are permitted)")
	ErrBlockedAddress   = errors.New("target address is in a blocked private or local network range")
	ErrTooManyRedirects = errors.New("stopped after too many redirects")
)

var blockedCIDRs []*net.IPNet

func init() {
	cidrs := []string{
		"0.0.0.0/8",          // Current network / unspecified IPv4
		"10.0.0.0/8",         // RFC1918 private
		"100.64.0.0/10",      // CGNAT / Tailscale
		"127.0.0.0/8",        // Loopback
		"169.254.0.0/16",     // Link-local / cloud metadata (169.254.169.254)
		"172.16.0.0/12",      // RFC1918 private
		"192.0.0.0/24",       // IETF protocol assignments
		"192.0.2.0/24",       // TEST-NET-1
		"192.168.0.0/16",     // RFC1918 private
		"198.18.0.0/15",      // Benchmarking
		"198.51.100.0/24",    // TEST-NET-2
		"203.0.113.0/24",     // TEST-NET-3
		"224.0.0.0/4",        // Multicast
		"240.0.0.0/4",        // Reserved / broadcast
		"::/128",             // Unspecified IPv6
		"::1/128",            // Loopback IPv6
		"fc00::/7",           // Unique local IPv6 (ULA)
		"fe80::/10",          // Link-local IPv6
		"ff00::/8",           // Multicast IPv6
		"100::/64",           // Discard-only IPv6
		"2001:db8::/32",      // Documentation IPv6
	}
	for _, raw := range cidrs {
		_, network, err := net.ParseCIDR(raw)
		if err != nil {
			panic(err)
		}
		blockedCIDRs = append(blockedCIDRs, network)
	}
}

// IsBlockedIP returns true if ip falls in any loopback, private, link-local,
// CGNAT, multicast, or reserved range (including IPv4-mapped IPv6 addresses).
func IsBlockedIP(ip net.IP) bool {
	if ip == nil {
		return true
	}
	// Unwrap IPv4-mapped IPv6 addresses like ::ffff:127.0.0.1
	if v4 := ip.To4(); v4 != nil {
		ip = v4
	}
	if ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast() ||
		ip.IsLinkLocalMulticast() || ip.IsMulticast() || ip.IsUnspecified() {
		return true
	}
	for _, network := range blockedCIDRs {
		if network.Contains(ip) {
			return true
		}
	}
	return false
}

// ValidateHTTPURL parses raw and ensures it uses http:// or https:// with a non-empty host.
// If allowPrivate is false, literal private/loopback/metadata IPs and localhost names are rejected immediately.
func ValidateHTTPURL(raw string, allowPrivate bool) (*url.URL, error) {
	u, err := url.Parse(strings.TrimSpace(raw))
	if err != nil {
		return nil, fmt.Errorf("invalid URL: %w", err)
	}
	scheme := strings.ToLower(u.Scheme)
	if scheme != "http" && scheme != "https" {
		return nil, ErrDisallowedScheme
	}
	host := strings.TrimSpace(u.Hostname())
	if host == "" {
		return nil, errors.New("missing URL host")
	}
	if !allowPrivate {
		lowerHost := strings.ToLower(strings.TrimSuffix(host, "."))
		if lowerHost == "localhost" || strings.HasSuffix(lowerHost, ".localhost") || strings.HasSuffix(lowerHost, ".internal") {
			return nil, ErrBlockedAddress
		}
		if ip := net.ParseIP(host); ip != nil && IsBlockedIP(ip) {
			return nil, ErrBlockedAddress
		}
	}
	return u, nil
}

// NewSafeHTTPClient builds an http.Client that validates schemes, resolves DNS and blocks
// private/local IPs at dial time (mitigating DNS rebinding), and validates every redirect hop.
func NewSafeHTTPClient(timeout time.Duration, allowPrivate bool) *http.Client {
	dialer := &net.Dialer{
		Timeout:   15 * time.Second,
		KeepAlive: 30 * time.Second,
	}

	transport := &http.Transport{
		Proxy:                 http.ProxyFromEnvironment,
		ForceAttemptHTTP2:     true,
		MaxIdleConns:          64,
		MaxIdleConnsPerHost:   16,
		IdleConnTimeout:       60 * time.Second,
		TLSHandshakeTimeout:   15 * time.Second,
		ResponseHeaderTimeout: 25 * time.Second,
		ExpectContinueTimeout: 2 * time.Second,
		DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			host, port, err := net.SplitHostPort(addr)
			if err != nil {
				return nil, err
			}
			if allowPrivate {
				return dialer.DialContext(ctx, network, addr)
			}

			ips, err := net.DefaultResolver.LookupIPAddr(ctx, host)
			if err != nil {
				return nil, err
			}
			if len(ips) == 0 {
				return nil, fmt.Errorf("no IP addresses resolved for %s", host)
			}

			var firstValid net.IP
			for _, ipAddr := range ips {
				if IsBlockedIP(ipAddr.IP) {
					return nil, fmt.Errorf("%w: %s", ErrBlockedAddress, ipAddr.IP.String())
				}
				if firstValid == nil {
					firstValid = ipAddr.IP
				}
			}
			// Dial the validated IP directly so DNS cannot rebind between lookup and connect
			return dialer.DialContext(ctx, network, net.JoinHostPort(firstValid.String(), port))
		},
	}

	return &http.Client{
		Timeout:   timeout,
		Transport: transport,
		CheckRedirect: func(req *http.Request, via []*http.Request) error {
			if len(via) >= 10 {
				return ErrTooManyRedirects
			}
			if _, err := ValidateHTTPURL(req.URL.String(), allowPrivate); err != nil {
				return err
			}
			return nil
		},
	}
}
