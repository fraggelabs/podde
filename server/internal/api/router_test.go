package api

import (
	"bytes"
	"net/http"
	"net/http/httptest"
	"testing"

	"github.com/fraggelabs/podde/server/internal/auth"
	"github.com/fraggelabs/podde/server/internal/db"
	"github.com/fraggelabs/podde/server/internal/rss"
	podsSync "github.com/fraggelabs/podde/server/internal/sync"
	"github.com/fraggelabs/podde/server/internal/web"
)

func TestAPI_HealthAuthAndProtectedSync(t *testing.T) {
	store, err := db.Open(":memory:")
	if err != nil {
		t.Fatalf("open db: %v", err)
	}
	defer store.Close()

	guard := auth.NewGuard("super-secret-podde-key")
	poller := rss.NewPoller(store, 0)
	engine := podsSync.NewEngine(store, nil)
	handler := NewServer(store, guard, poller, engine, web.Handler())

	// 1. Health endpoint is public
	req := httptest.NewRequest(http.MethodGet, "/api/v1/health", nil)
	rec := httptest.NewRecorder()
	handler.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200 on health, got %d", rec.Code)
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

	// 4. Web login issues HttpOnly session cookie that grants access to protected endpoints
	loginReq := httptest.NewRequest(http.MethodPost, "/api/v1/auth/login", bytes.NewBufferString(`{"apiKey":"super-secret-podde-key"}`))
	loginRec := httptest.NewRecorder()
	handler.ServeHTTP(loginRec, loginReq)
	if loginRec.Code != http.StatusOK {
		t.Fatalf("expected 200 on login, got %d", loginRec.Code)
	}
	cookies := loginRec.Result().Cookies()
	if len(cookies) == 0 || cookies[0].Name != auth.SessionCookieName || !cookies[0].HttpOnly {
		t.Fatalf("expected HttpOnly session cookie, got %+v", cookies)
	}

	podsReq := httptest.NewRequest(http.MethodGet, "/api/v1/podcasts", nil)
	podsReq.AddCookie(cookies[0])
	podsRec := httptest.NewRecorder()
	handler.ServeHTTP(podsRec, podsReq)
	if podsRec.Code != http.StatusOK {
		t.Fatalf("expected 200 with session cookie, got %d", podsRec.Code)
	}

	// 5. Embedded Web App assets & SPA fallback serve 200 OK
	for _, path := range []string{"/", "/styles.css", "/app.js", "/icon.png", "/manifest.webmanifest", "/queue"} {
		wReq := httptest.NewRequest(http.MethodGet, path, nil)
		wRec := httptest.NewRecorder()
		handler.ServeHTTP(wRec, wReq)
		if wRec.Code != http.StatusOK {
			t.Fatalf("expected 200 on web path %s, got %d", path, wRec.Code)
		}
		if wRec.Body.Len() == 0 {
			t.Fatalf("expected non-empty body for web path %s", path)
		}
	}
}
