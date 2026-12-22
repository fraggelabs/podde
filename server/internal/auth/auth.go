package auth

import (
	"crypto/hmac"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"
	"net"
	"net/http"
	"strings"
	"sync"
	"time"
)

const SessionCookieName = "podde_session"

type Guard struct {
	apiKey       []byte
	sessionToken string

	mu       sync.Mutex
	failures map[string][]time.Time
}

func NewGuard(apiKey string) *Guard {
	mac := hmac.New(sha256.New, []byte(apiKey))
	mac.Write([]byte("podde-web-session-v1"))
	return &Guard{
		apiKey:       []byte(apiKey),
		sessionToken: hex.EncodeToString(mac.Sum(nil)),
		failures:     make(map[string][]time.Time),
	}
}

func (g *Guard) VerifyAPIKey(candidate string) bool {
	c := []byte(strings.TrimSpace(candidate))
	if len(c) != len(g.apiKey) {
		return false
	}
	return subtle.ConstantTimeCompare(c, g.apiKey) == 1
}

func (g *Guard) IsAuthenticated(r *http.Request) bool {
	if authHeader := r.Header.Get("Authorization"); authHeader != "" {
		if token, ok := strings.CutPrefix(authHeader, "Bearer "); ok {
			return g.VerifyAPIKey(token)
		}
	}
	if cookie, err := r.Cookie(SessionCookieName); err == nil {
		c := []byte(cookie.Value)
		expected := []byte(g.sessionToken)
		if len(c) == len(expected) && subtle.ConstantTimeCompare(c, expected) == 1 {
			return true
		}
	}
	return false
}

func (g *Guard) SetSessionCookie(w http.ResponseWriter, r *http.Request) {
	isHTTPS := r.TLS != nil || strings.EqualFold(r.Header.Get("X-Forwarded-Proto"), "https")
	http.SetCookie(w, &http.Cookie{
		Name:     SessionCookieName,
		Value:    g.sessionToken,
		Path:     "/",
		HttpOnly: true,
		Secure:   isHTTPS,
		SameSite: http.SameSiteLaxMode,
		MaxAge:   60 * 60 * 24 * 30, // 30 days
	})
}

func (g *Guard) ClearSessionCookie(w http.ResponseWriter) {
	http.SetCookie(w, &http.Cookie{
		Name:     SessionCookieName,
		Value:    "",
		Path:     "/",
		HttpOnly: true,
		SameSite: http.SameSiteLaxMode,
		MaxAge:   -1,
	})
}

func (g *Guard) Middleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !g.IsAuthenticated(r) {
			http.Error(w, `{"error":"unauthorized"}`, http.StatusUnauthorized)
			return
		}
		next.ServeHTTP(w, r)
	})
}

// CheckRateLimit rejects IPs with >= 15 failed login attempts in the last 5 minutes.
func (g *Guard) CheckRateLimit(r *http.Request) bool {
	ip := clientIP(r)
	now := time.Now()
	cutoff := now.Add(-5 * time.Minute)

	g.mu.Lock()
	defer g.mu.Unlock()

	recent := g.failures[ip][:0]
	for _, ts := range g.failures[ip] {
		if ts.After(cutoff) {
			recent = append(recent, ts)
		}
	}
	if len(recent) == 0 {
		delete(g.failures, ip)
	} else {
		g.failures[ip] = recent
	}
	return len(recent) < 15
}

func (g *Guard) RecordLoginFailure(r *http.Request) {
	ip := clientIP(r)
	g.mu.Lock()
	defer g.mu.Unlock()
	g.failures[ip] = append(g.failures[ip], time.Now())
}

func clientIP(r *http.Request) string {
	if fwd := r.Header.Get("X-Forwarded-For"); fwd != "" {
		first := strings.TrimSpace(strings.Split(fwd, ",")[0])
		if first != "" {
			return first
		}
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}
