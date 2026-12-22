package api

import (
	"bytes"
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/fraggelabs/podde/server/internal/auth"
	"github.com/fraggelabs/podde/server/internal/db"
	"github.com/fraggelabs/podde/server/internal/rss"
	podsSync "github.com/fraggelabs/podde/server/internal/sync"
	"github.com/fraggelabs/podde/server/internal/web"
)

func newTestServer(t *testing.T, trustProxy, allowPrivate bool) (*db.Store, http.Handler) {
	t.Helper()
	store, err := db.Open(":memory:")
	if err != nil {
		t.Fatalf("open db: %v", err)
	}
	t.Cleanup(func() { _ = store.Close() })

	guard := auth.NewGuard("super-secret-podde-key", store, trustProxy)
	poller := rss.NewPoller(store, 0, allowPrivate)
	engine := podsSync.NewEngine(store, nil)
	handler := NewServer(store, guard, poller, engine, web.Handler(), allowPrivate)
	return store, handler
}

func TestAPI_HealthAuthSecurityHeadersAndWebAssets(t *testing.T) {
	_, handler := newTestServer(t, false, false)

	// 1. Health endpoint is public and includes security headers
	req := httptest.NewRequest(http.MethodGet, "/api/v1/health", nil)
	rec := httptest.NewRecorder()
	handler.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200 on health, got %d", rec.Code)
	}
	for _, hdr := range []string{"Content-Security-Policy", "X-Content-Type-Options", "X-Frame-Options", "Referrer-Policy"} {
		if rec.Header().Get(hdr) == "" {
			t.Fatalf("missing security header %s", hdr)
		}
	}

	// 2. Sync rejects unauthenticated requests
	req = httptest.NewRequest(http.MethodPost, "/api/v1/sync", bytes.NewBufferString(`{"since":0}`))
	rec = httptest.NewRecorder()
	handler.ServeHTTP(rec, req)
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("expected 401 without token, got %d", rec.Code)
	}

	// 3. Sync succeeds with Bearer API key
	req = httptest.NewRequest(http.MethodPost, "/api/v1/sync", bytes.NewBufferString(`{"since":0}`))
	req.Header.Set("Authorization", "Bearer super-secret-podde-key")
	rec = httptest.NewRecorder()
	handler.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200 with bearer token, got %d (%s)", rec.Code, rec.Body.String())
	}

	// 4. Web login issues HttpOnly SameSite=Strict session cookie that grants access & revokes on logout
	loginReq := httptest.NewRequest(http.MethodPost, "/api/v1/auth/login", bytes.NewBufferString(`{"apiKey":"super-secret-podde-key"}`))
	loginRec := httptest.NewRecorder()
	handler.ServeHTTP(loginRec, loginReq)
	if loginRec.Code != http.StatusOK {
		t.Fatalf("expected 200 on login, got %d", loginRec.Code)
	}
	cookies := loginRec.Result().Cookies()
	if len(cookies) == 0 || cookies[0].Name != auth.SessionCookieName || !cookies[0].HttpOnly || cookies[0].SameSite != http.SameSiteStrictMode {
		t.Fatalf("expected HttpOnly SameSite=Strict session cookie, got %+v", cookies)
	}

	podsReq := httptest.NewRequest(http.MethodGet, "/api/v1/podcasts", nil)
	podsReq.AddCookie(cookies[0])
	podsRec := httptest.NewRecorder()
	handler.ServeHTTP(podsRec, podsReq)
	if podsRec.Code != http.StatusOK {
		t.Fatalf("expected 200 with session cookie, got %d", podsRec.Code)
	}

	// Logout must revoke the session server-side so replaying the old cookie fails with 401
	logoutReq := httptest.NewRequest(http.MethodPost, "/api/v1/auth/logout", nil)
	logoutReq.AddCookie(cookies[0])
	logoutRec := httptest.NewRecorder()
	handler.ServeHTTP(logoutRec, logoutReq)
	if logoutRec.Code != http.StatusOK {
		t.Fatalf("expected 200 on logout, got %d", logoutRec.Code)
	}

	replayReq := httptest.NewRequest(http.MethodGet, "/api/v1/podcasts", nil)
	replayReq.AddCookie(cookies[0])
	replayRec := httptest.NewRecorder()
	handler.ServeHTTP(replayRec, replayReq)
	if replayRec.Code != http.StatusUnauthorized {
		t.Fatalf("expected 401 when replaying revoked session cookie, got %d", replayRec.Code)
	}

	// 5. Embedded Web App assets & SPA fallback serve 200 OK
	for _, path := range []string{"/", "/styles.css", "/app.js", "/icon.png", "/manifest.webmanifest", "/queue"} {
		wReq := httptest.NewRequest(http.MethodGet, path, nil)
		wRec := httptest.NewRecorder()
		handler.ServeHTTP(wRec, wReq)
		if wRec.Code != http.StatusOK || wRec.Body.Len() == 0 {
			t.Fatalf("expected 200 non-empty on web path %s, got %d", path, wRec.Code)
		}
	}
}

func TestAPI_RateLimitBlocksSpoofedXFFAndBearerBruteForce(t *testing.T) {
	_, handler := newTestServer(t, false, false)

	// Send 15 invalid login attempts rotating spoofed X-Forwarded-For headers from same RemoteAddr
	for i := 0; i < 15; i++ {
		req := httptest.NewRequest(http.MethodPost, "/api/v1/auth/login", bytes.NewBufferString(`{"apiKey":"wrong"}`))
		req.RemoteAddr = "203.0.113.5:12345"
		req.Header.Set("X-Forwarded-For", fmt.Sprintf("198.51.100.%d", i+1))
		rec := httptest.NewRecorder()
		handler.ServeHTTP(rec, req)
		if rec.Code != http.StatusUnauthorized {
			t.Fatalf("attempt %d: expected 401, got %d", i+1, rec.Code)
		}
	}

	// 16th login attempt must be rate limited (429) despite another spoofed X-Forwarded-For
	req := httptest.NewRequest(http.MethodPost, "/api/v1/auth/login", bytes.NewBufferString(`{"apiKey":"super-secret-podde-key"}`))
	req.RemoteAddr = "203.0.113.5:12345"
	req.Header.Set("X-Forwarded-For", "198.51.100.250")
	rec := httptest.NewRecorder()
	handler.ServeHTTP(rec, req)
	if rec.Code != http.StatusTooManyRequests {
		t.Fatalf("expected 429 after 15 failed logins despite spoofed XFF, got %d", rec.Code)
	}

	// Bearer brute-force from a distinct IP must also be throttled after 15 failures
	for i := 0; i < 15; i++ {
		bReq := httptest.NewRequest(http.MethodGet, "/api/v1/podcasts", nil)
		bReq.RemoteAddr = "203.0.113.99:54321"
		bReq.Header.Set("Authorization", "Bearer wrong-token")
		bRec := httptest.NewRecorder()
		handler.ServeHTTP(bRec, bReq)
		if bRec.Code != http.StatusUnauthorized {
			t.Fatalf("bearer attempt %d: expected 401, got %d", i+1, bRec.Code)
		}
	}
	bReq := httptest.NewRequest(http.MethodGet, "/api/v1/podcasts", nil)
	bReq.RemoteAddr = "203.0.113.99:54321"
	bReq.Header.Set("Authorization", "Bearer super-secret-podde-key")
	bRec := httptest.NewRecorder()
	handler.ServeHTTP(bRec, bReq)
	if bRec.Code != http.StatusTooManyRequests {
		t.Fatalf("expected 429 on throttled Bearer IP, got %d", bRec.Code)
	}
}

func TestAPI_CSRFBlocksCrossSiteCookieMutationsAndSupportsTrustedProxy(t *testing.T) {
	_, handler := newTestServer(t, true, false)

	// Login behind reverse proxy (HTTPS)
	loginReq := httptest.NewRequest(http.MethodPost, "/api/v1/auth/login", bytes.NewBufferString(`{"apiKey":"super-secret-podde-key"}`))
	loginReq.Host = "podde.example.com"
	loginReq.Header.Set("X-Forwarded-Proto", "https")
	loginRec := httptest.NewRecorder()
	handler.ServeHTTP(loginRec, loginReq)
	cookie := loginRec.Result().Cookies()[0]
	if !cookie.Secure {
		t.Fatalf("expected Secure cookie when trustProxy=true and X-Forwarded-Proto=https")
	}

	// Cross-site POST with Sec-Fetch-Site: cross-site must be rejected (403)
	evilReq := httptest.NewRequest(http.MethodPost, "/api/v1/episodes/mark-all-played", bytes.NewBufferString(`{}`))
	evilReq.Host = "podde.example.com"
	evilReq.Header.Set("X-Forwarded-Proto", "https")
	evilReq.Header.Set("Sec-Fetch-Site", "cross-site")
	evilReq.Header.Set("Origin", "https://evil.example")
	evilReq.AddCookie(cookie)
	evilRec := httptest.NewRecorder()
	handler.ServeHTTP(evilRec, evilReq)
	if evilRec.Code != http.StatusForbidden {
		t.Fatalf("expected 403 for cross-site cookie POST, got %d", evilRec.Code)
	}

	// Same-origin POST behind reverse proxy must succeed (200)
	okReq := httptest.NewRequest(http.MethodPost, "/api/v1/episodes/mark-all-played", bytes.NewBufferString(`{}`))
	okReq.Host = "podde.example.com"
	okReq.Header.Set("X-Forwarded-Proto", "https")
	okReq.Header.Set("Origin", "https://podde.example.com")
	okReq.Header.Set("Sec-Fetch-Site", "same-origin")
	okReq.AddCookie(cookie)
	okRec := httptest.NewRecorder()
	handler.ServeHTTP(okRec, okReq)
	if okRec.Code != http.StatusOK {
		t.Fatalf("expected 200 for same-origin reverse-proxied cookie POST, got %d", okRec.Code)
	}
}

func TestAPI_SSRFBlockedAndStreamProxyNeverLeaksAuthHeaders(t *testing.T) {
	// 1. Default server (allowPrivate=false) blocks private/metadata SSRF on preview, subscribe & stream
	store, handler := newTestServer(t, false, false)

	prevReq := httptest.NewRequest(http.MethodGet, "/api/v1/podcasts/preview?feedUrl=http://169.254.169.254/latest/meta-data/", nil)
	prevReq.Header.Set("Authorization", "Bearer super-secret-podde-key")
	prevRec := httptest.NewRecorder()
	handler.ServeHTTP(prevRec, prevReq)
	if prevRec.Code != http.StatusBadRequest {
		t.Fatalf("expected 400 blocking metadata SSRF preview, got %d", prevRec.Code)
	}

	subReq := httptest.NewRequest(http.MethodPost, "/api/v1/podcasts", bytes.NewBufferString(`{"feedUrl":"http://127.0.0.1:8080/internal.xml"}`))
	subReq.Header.Set("Authorization", "Bearer super-secret-podde-key")
	subRec := httptest.NewRecorder()
	handler.ServeHTTP(subRec, subReq)
	if subRec.Code != http.StatusBadRequest {
		t.Fatalf("expected 400 blocking loopback SSRF subscribe, got %d", subRec.Code)
	}

	// Seed an episode with a private enclosure URL directly in DB and verify /api/v1/stream blocks it
	ctx := context.Background()
	_, _ = store.UpsertSubscriptionLWW(ctx, "https://public.example/feed.xml", 1, false, 1)
	_ = store.UpsertEpisodes(ctx, "https://public.example/feed.xml", []db.Episode{{
		FeedURL:  "https://public.example/feed.xml",
		GUID:     "ssrf-ep",
		Title:    "SSRF Attempt",
		AudioURL: "http://127.0.0.1:9999/secret",
	}})
	streamReq := httptest.NewRequest(http.MethodGet, "/api/v1/stream?feedUrl=https://public.example/feed.xml&guid=ssrf-ep", nil)
	streamReq.Header.Set("Authorization", "Bearer super-secret-podde-key")
	streamRec := httptest.NewRecorder()
	handler.ServeHTTP(streamRec, streamReq)
	if streamRec.Code != http.StatusBadRequest {
		t.Fatalf("expected 400 blocking private audio stream URL, got %d", streamRec.Code)
	}

	// 2. Verify Range is forwarded while Cookie and Authorization are NEVER leaked upstream
	var seenRange, seenAuth, seenCookie string
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		seenRange = r.Header.Get("Range")
		seenAuth = r.Header.Get("Authorization")
		seenCookie = r.Header.Get("Cookie")
		w.Header().Set("Content-Type", "audio/mpeg")
		w.Header().Set("Accept-Ranges", "bytes")
		w.WriteHeader(http.StatusPartialContent)
		_, _ = w.Write([]byte("AUDIOBYTES"))
	}))
	defer upstream.Close()

	store2, handler2 := newTestServer(t, false, true)
	_, _ = store2.UpsertSubscriptionLWW(ctx, "https://public.example/feed.xml", 1, false, 1)
	_ = store2.UpsertEpisodes(ctx, "https://public.example/feed.xml", []db.Episode{{
		FeedURL:  "https://public.example/feed.xml",
		GUID:     "ok-ep",
		Title:    "Audio Ep",
		AudioURL: upstream.URL + "/ep.mp3",
	}})

	sReq := httptest.NewRequest(http.MethodGet, "/api/v1/stream?feedUrl=https://public.example/feed.xml&guid=ok-ep", nil)
	sReq.Header.Set("Authorization", "Bearer super-secret-podde-key")
	sReq.Header.Set("Cookie", "podde_session=secret-cookie-value")
	sReq.Header.Set("Range", "bytes=0-9")
	sRec := httptest.NewRecorder()
	handler2.ServeHTTP(sRec, sReq)
	if sRec.Code != http.StatusPartialContent || strings.TrimSpace(sRec.Body.String()) != "AUDIOBYTES" {
		t.Fatalf("expected 206 AUDIOBYTES, got %d %q", sRec.Code, sRec.Body.String())
	}
	if seenRange != "bytes=0-9" {
		t.Fatalf("expected Range header forwarded, got %q", seenRange)
	}
	if seenAuth != "" || seenCookie != "" {
		t.Fatalf("upstream received leaked credentials: auth=%q cookie=%q", seenAuth, seenCookie)
	}
}
