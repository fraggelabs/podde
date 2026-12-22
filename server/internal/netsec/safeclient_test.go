package netsec

import (
	"errors"
	"net"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

func TestIsBlockedIP(t *testing.T) {
	blocked := []string{
		"127.0.0.1",
		"127.0.1.1",
		"10.0.0.1",
		"172.16.0.1",
		"172.31.255.254",
		"192.168.1.50",
		"169.254.169.254",
		"100.64.0.1",
		"0.0.0.0",
		"::1",
		"fc00::1",
		"fd12:3456::1",
		"fe80::1",
		"::ffff:127.0.0.1",
		"::ffff:169.254.169.254",
		"::ffff:192.168.1.1",
	}
	for _, raw := range blocked {
		ip := net.ParseIP(raw)
		if !IsBlockedIP(ip) {
			t.Errorf("expected IP %s to be blocked", raw)
		}
	}

	allowed := []string{
		"1.1.1.1",
		"8.8.8.8",
		"93.184.216.34",
		"2606:4700:4700::1111",
	}
	for _, raw := range allowed {
		ip := net.ParseIP(raw)
		if IsBlockedIP(ip) {
			t.Errorf("expected public IP %s to be allowed", raw)
		}
	}
}

func TestValidateHTTPURL_BlocksUnsafeSchemesAndInternalTargets(t *testing.T) {
	disallowed := []string{
		"file:///etc/passwd",
		"gopher://127.0.0.1:6379/",
		"javascript:alert(1)",
		"http://localhost:7633/api/v1/health",
		"http://127.0.0.1:8080/admin",
		"http://169.254.169.254/latest/meta-data/",
		"http://192.168.1.1/status",
		"http://[::1]:8080/",
		"http://service.internal/feed.xml",
	}
	for _, raw := range disallowed {
		if _, err := ValidateHTTPURL(raw, false); err == nil {
			t.Errorf("expected URL %q to be rejected", raw)
		}
	}

	if _, err := ValidateHTTPURL("https://feeds.example.com/podcast.xml", false); err != nil {
		t.Fatalf("expected public https URL to pass, got %v", err)
	}
}

func TestSafeHTTPClient_BlocksLoopbackDialAtConnectTime(t *testing.T) {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	}))
	defer ts.Close()

	client := NewSafeHTTPClient(5*time.Second, false)
	_, err := client.Get(ts.URL)
	if err == nil {
		t.Fatalf("expected safe client to block connection to loopback %s", ts.URL)
	}
	if !errors.Is(err, ErrBlockedAddress) {
		t.Fatalf("expected ErrBlockedAddress, got %v", err)
	}
}
