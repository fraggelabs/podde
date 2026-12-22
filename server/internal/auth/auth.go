package auth

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"net"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
)

const (
	SessionCookieName = "podde_session"
	SessionTTL        = 30 * 24 * time.Hour

	maxAuthFailuresWindow = 15
	authFailureWindow     = 5 * time.Minute
	maxTrackedRateLimitIP = 4096
)

type SessionStore interface {
	CreateSession(ctx context.Context, tokenHash string, expiresAtMs int64) error
	ValidateSession(ctx context.Context, tokenHash string, nowMs int64) (bool, error)
	DeleteSession(ctx context.Context, tokenHash string) error
}

type Guard struct {
	apiKeyDigest [32]byte
	sessions     SessionStore
	trustProxy   bool

	mu       sync.Mutex
	failures map[string][]time.Time
}

func NewGuard(apiKey string, sessions SessionStore, trustProxy bool) *Guard {
	return &Guard{
		apiKeyDigest: sha256.Sum256([]byte(strings.TrimSpace(apiKey))),
		sessions:     sessions,
		trustProxy:   trustProxy,
		failures:     make(map[string][]time.Time),
	}
}

// VerifyAPIKey compares the SHA-256 digests in constant time, eliminating length side-channels.
func (g *Guard) VerifyAPIKey(candidate string) bool {
	trimmed := strings.TrimSpace(candidate)
	if trimmed == "" {
		return false
	}
	digest := sha256.Sum256([]byte(trimmed))
	return subtle.ConstantTimeCompare(digest[:], g.apiKeyDigest[:]) == 1
}

func (g *Guard) IsBearerAuthenticated(r *http.Request) bool {
	if authHeader := r.Header.Get("Authorization"); authHeader != "" {
		if token, ok := strings.CutPrefix(authHeader, "Bearer "); ok {
			return g.VerifyAPIKey(token)
		}
	}
	return false
}

func (g *Guard) IsCookieAuthenticated(r *http.Request) bool {
	if g.sessions == nil {
		return false
	}
	cookie, err := r.Cookie(SessionCookieName)
	if err != nil || strings.TrimSpace(cookie.Value) == "" {
		return false
	}
	ok, err := g.sessions.ValidateSession(r.Context(), hashToken(cookie.Value), time.Now().UnixMilli())
	return err == nil && ok
}

func (g *Guard) IsAuthenticated(r *http.Request) bool {
	return g.IsBearerAuthenticated(r) || g.IsCookieAuthenticated(r)
}

func (g *Guard) CreateSessionCookie(w http.ResponseWriter, r *http.Request) error {
	rawToken, err := generateSessionToken()
	if err != nil {
		return err
	}
	expiresAt := time.Now().Add(SessionTTL).UnixMilli()
	if g.sessions != nil {
		if err := g.sessions.CreateSession(r.Context(), hashToken(rawToken), expiresAt); err != nil {
			return err
		}
	}
	http.SetCookie(w, &http.Cookie{
		Name:     SessionCookieName,
		Value:    rawToken,
		Path:     "/",
		HttpOnly: true,
		Secure:   g.isRequestHTTPS(r),
		SameSite: http.SameSiteStrictMode,
		MaxAge:   int(SessionTTL.Seconds()),
	})
	return nil
}

func (g *Guard) ClearSessionCookie(w http.ResponseWriter, r *http.Request) {
	if g.sessions != nil {
		if cookie, err := r.Cookie(SessionCookieName); err == nil && cookie.Value != "" {
			_ = g.sessions.DeleteSession(r.Context(), hashToken(cookie.Value))
		}
	}
	http.SetCookie(w, &http.Cookie{
		Name:     SessionCookieName,
		Value:    "",
		Path:     "/",
		HttpOnly: true,
		Secure:   g.isRequestHTTPS(r),
		SameSite: http.SameSiteStrictMode,
		MaxAge:   -1,
	})
}

// Middleware enforces authentication, rate-limits failed Bearer token attempts,
// and validates CSRF Origin / Sec-Fetch-Site on state-changing cookie-authenticated requests.
func (g *Guard) Middleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if authHeader := r.Header.Get("Authorization"); authHeader != "" {
			if !g.CheckRateLimit(r) {
				w.Header().Set("Content-Type", "application/json; charset=utf-8")
				http.Error(w, `{"error":"too many authentication attempts, try again later"}`, http.StatusTooManyRequests)
				return
			}
			if g.IsBearerAuthenticated(r) {
				next.ServeHTTP(w, r)
				return
			}
			g.RecordAuthFailure(r)
			w.Header().Set("Content-Type", "application/json; charset=utf-8")
			http.Error(w, `{"error":"unauthorized"}`, http.StatusUnauthorized)
			return
		}

		if g.IsCookieAuthenticated(r) {
			if isStateChangingMethod(r.Method) && !g.verifyCSRF(r) {
				w.Header().Set("Content-Type", "application/json; charset=utf-8")
				http.Error(w, `{"error":"cross-origin request blocked"}`, http.StatusForbidden)
				return
			}
			next.ServeHTTP(w, r)
			return
		}

		w.Header().Set("Content-Type", "application/json; charset=utf-8")
		http.Error(w, `{"error":"unauthorized"}`, http.StatusUnauthorized)
	})
}

// CheckRateLimit rejects IPs with >= 15 failed auth attempts in the last 5 minutes.
func (g *Guard) CheckRateLimit(r *http.Request) bool {
	ip := g.clientIP(r)
	now := time.Now()
	cutoff := now.Add(-authFailureWindow)

	g.mu.Lock()
	defer g.mu.Unlock()

	recent := g.pruneIP(ip, cutoff)
	return len(recent) < maxAuthFailuresWindow
}

func (g *Guard) RecordAuthFailure(r *http.Request) {
	ip := g.clientIP(r)
	now := time.Now()
	cutoff := now.Add(-authFailureWindow)

	g.mu.Lock()
	defer g.mu.Unlock()

	// Evict stale entries if map approaches cap to prevent unbounded memory growth
	if len(g.failures) >= maxTrackedRateLimitIP {
		for k := range g.failures {
			g.pruneIP(k, cutoff)
		}
		// Hard cap safety if still full under active distributed flood
		if len(g.failures) >= maxTrackedRateLimitIP {
			for k := range g.failures {
				delete(g.failures, k)
				if len(g.failures) < maxTrackedRateLimitIP/2 {
					break
				}
			}
		}
	}

	g.failures[ip] = append(g.pruneIP(ip, cutoff), now)
}

func (g *Guard) pruneIP(ip string, cutoff time.Time) []time.Time {
	list := g.failures[ip]
	if len(list) == 0 {
		delete(g.failures, ip)
		return nil
	}
	recent := list[:0]
	for _, ts := range list {
		if ts.After(cutoff) {
			recent = append(recent, ts)
		}
	}
	if len(recent) == 0 {
		delete(g.failures, ip)
		return nil
	}
	g.failures[ip] = recent
	return recent
}

func (g *Guard) isRequestHTTPS(r *http.Request) bool {
	if r.TLS != nil {
		return true
	}
	if g.trustProxy && strings.EqualFold(strings.TrimSpace(r.Header.Get("X-Forwarded-Proto")), "https") {
		return true
	}
	return false
}

func (g *Guard) effectiveHost(r *http.Request) string {
	if g.trustProxy {
		if fwdHost := strings.TrimSpace(strings.Split(r.Header.Get("X-Forwarded-Host"), ",")[0]); fwdHost != "" {
			return strings.ToLower(fwdHost)
		}
	}
	return strings.ToLower(strings.TrimSpace(r.Host))
}

func (g *Guard) verifyCSRF(r *http.Request) bool {
	// Reject explicitly cross-site Fetch Metadata requests immediately
	if sfs := strings.ToLower(strings.TrimSpace(r.Header.Get("Sec-Fetch-Site"))); sfs != "" {
		if sfs == "cross-site" {
			return false
		}
		if sfs == "same-origin" || sfs == "none" {
			return true
		}
	}

	// Validate Origin header (if present) against the effective host & scheme
	if origin := strings.TrimSpace(r.Header.Get("Origin")); origin != "" {
		u, err := url.Parse(origin)
		if err != nil || u.Host == "" {
			return false
		}
		expectedScheme := "http"
		if g.isRequestHTTPS(r) {
			expectedScheme = "https"
		}
		return strings.EqualFold(u.Scheme, expectedScheme) && strings.EqualFold(u.Host, g.effectiveHost(r))
	}

	// Non-browser or same-origin callers that send neither Origin nor Sec-Fetch-Site (e.g. curl/tests)
	return true
}

func (g *Guard) clientIP(r *http.Request) string {
	if g.trustProxy {
		if fwd := r.Header.Get("X-Forwarded-For"); fwd != "" {
			first := strings.TrimSpace(strings.Split(fwd, ",")[0])
			if net.ParseIP(first) != nil {
				return first
			}
		}
		if realIP := strings.TrimSpace(r.Header.Get("X-Real-IP")); net.ParseIP(realIP) != nil {
			return realIP
		}
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}

func isStateChangingMethod(method string) bool {
	switch method {
	case http.MethodPost, http.MethodPut, http.MethodPatch, http.MethodDelete:
		return true
	default:
		return false
	}
}

func generateSessionToken() (string, error) {
	buf := make([]byte, 32)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return base64.RawURLEncoding.EncodeToString(buf), nil
}

func hashToken(token string) string {
	sum := sha256.Sum256([]byte(token))
	return hex.EncodeToString(sum[:])
}
