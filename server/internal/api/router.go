package api

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/fraggelabs/podde/server/internal/auth"
	"github.com/fraggelabs/podde/server/internal/db"
	"github.com/fraggelabs/podde/server/internal/netsec"
	"github.com/fraggelabs/podde/server/internal/rss"
	podsSync "github.com/fraggelabs/podde/server/internal/sync"
)

type Server struct {
	store             *db.Store
	guard             *auth.Guard
	poller            *rss.Poller
	syncEng           *podsSync.Engine
	webUI             http.Handler
	streamClient      *http.Client
	allowPrivateFeeds bool
}

func NewServer(
	store *db.Store,
	guard *auth.Guard,
	poller *rss.Poller,
	syncEng *podsSync.Engine,
	webUI http.Handler,
	allowPrivateFeeds bool,
) http.Handler {
	s := &Server{
		store:             store,
		guard:             guard,
		poller:            poller,
		syncEng:           syncEng,
		webUI:             webUI,
		allowPrivateFeeds: allowPrivateFeeds,
		// Shared SSRF-safe HTTP client with connection pooling and no total timeout for long audio streams
		streamClient: netsec.NewSafeHTTPClient(0, allowPrivateFeeds),
	}

	mux := http.NewServeMux()

	// Unauthenticated health & auth endpoints
	mux.HandleFunc("GET /api/v1/health", s.handleHealth)
	mux.HandleFunc("POST /api/v1/auth/login", s.handleLogin)
	mux.HandleFunc("POST /api/v1/auth/logout", s.handleLogout)
	mux.HandleFunc("GET /api/v1/auth/me", s.handleMe)

	// Protected API endpoints
	protected := http.NewServeMux()
	protected.HandleFunc("POST /api/v1/sync", s.handleSync)

	protected.HandleFunc("GET /api/v1/podcasts", s.handleListPodcasts)
	protected.HandleFunc("POST /api/v1/podcasts", s.handleSubscribePodcast)
	protected.HandleFunc("DELETE /api/v1/podcasts", s.handleUnsubscribePodcast)
	protected.HandleFunc("POST /api/v1/podcasts/refresh", s.handleRefreshPodcasts)
	protected.HandleFunc("GET /api/v1/podcasts/preview", s.handlePreviewPodcast)
	protected.HandleFunc("GET /api/v1/search", s.handleSearch)

	protected.HandleFunc("GET /api/v1/playlists/new-releases", s.handleNewReleases)
	protected.HandleFunc("GET /api/v1/playlists/in-progress", s.handleInProgress)
	protected.HandleFunc("GET /api/v1/episodes", s.handleListEpisodes)
	protected.HandleFunc("PATCH /api/v1/episodes/state", s.handleUpdateEpisodeState)
	protected.HandleFunc("POST /api/v1/episodes/mark-all-played", s.handleMarkAllPlayed)

	protected.HandleFunc("GET /api/v1/queue", s.handleGetQueue)
	protected.HandleFunc("PUT /api/v1/queue", s.handlePutQueue)

	protected.HandleFunc("POST /api/v1/opml/import", s.handleImportOPML)
	protected.HandleFunc("GET /api/v1/opml/export", s.handleExportOPML)

	protected.HandleFunc("GET /api/v1/stream", s.handleStreamAudio)

	mux.Handle("/api/v1/", s.guard.Middleware(protected))

	if s.webUI != nil {
		mux.Handle("/", s.webUI)
	} else {
		mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
			writeJSON(w, http.StatusOK, map[string]string{
				"service": "podde-server",
				"status":  "ok",
			})
		})
	}

	return securityHeadersMiddleware(mux)
}

func securityHeadersMiddleware(next http.Handler) http.Handler {
	const csp = "default-src 'self'; " +
		"script-src 'self'; " +
		"style-src 'self' 'unsafe-inline'; " +
		"img-src 'self' https: http: data:; " +
		"media-src 'self'; " +
		"connect-src 'self'; " +
		"object-src 'none'; " +
		"base-uri 'self'; " +
		"form-action 'self'; " +
		"frame-ancestors 'none'"

	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		h := w.Header()
		h.Set("X-Content-Type-Options", "nosniff")
		h.Set("X-Frame-Options", "DENY")
		h.Set("Referrer-Policy", "no-referrer")
		h.Set("Content-Security-Policy", csp)
		next.ServeHTTP(w, r)
	})
}

func (s *Server) handleHealth(w http.ResponseWriter, _ *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{
		"status":  "ok",
		"service": "podde-server",
		"version": "0.3.1",
	})
}

func (s *Server) handleLogin(w http.ResponseWriter, r *http.Request) {
	if !s.guard.CheckRateLimit(r) {
		writeJSON(w, http.StatusTooManyRequests, map[string]string{"error": "too many attempts, try again later"})
		return
	}
	var body struct {
		APIKey string `json:"apiKey"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 4096)).Decode(&body); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid request body"})
		return
	}
	if !s.guard.VerifyAPIKey(body.APIKey) {
		s.guard.RecordAuthFailure(r)
		writeJSON(w, http.StatusUnauthorized, map[string]string{"error": "invalid api key"})
		return
	}
	if err := s.guard.CreateSessionCookie(w, r); err != nil {
		slog.Error("failed to create web session", "err", err)
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "internal server error"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]bool{"authenticated": true})
}

func (s *Server) handleLogout(w http.ResponseWriter, r *http.Request) {
	s.guard.ClearSessionCookie(w, r)
	writeJSON(w, http.StatusOK, map[string]bool{"authenticated": false})
}

func (s *Server) handleMe(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]bool{
		"authenticated": s.guard.IsAuthenticated(r),
	})
}

func (s *Server) handleSync(w http.ResponseWriter, r *http.Request) {
	var req podsSync.Request
	if err := json.NewDecoder(io.LimitReader(r.Body, 10<<20)).Decode(&req); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid sync payload"})
		return
	}
	resp, err := s.syncEng.Sync(r.Context(), req)
	if err != nil {
		slog.Error("sync failed", "err", err)
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "sync failed"})
		return
	}
	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) handleListPodcasts(w http.ResponseWriter, r *http.Request) {
	podcasts, err := s.store.ListActivePodcasts(r.Context())
	if err != nil {
		slog.Error("list podcasts failed", "err", err)
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "internal server error"})
		return
	}
	if podcasts == nil {
		podcasts = []db.Podcast{}
	}
	writeJSON(w, http.StatusOK, podcasts)
}

func (s *Server) handleSubscribePodcast(w http.ResponseWriter, r *http.Request) {
	var body struct {
		FeedURL string `json:"feedUrl"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 4096)).Decode(&body); err != nil || strings.TrimSpace(body.FeedURL) == "" {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "feedUrl is required"})
		return
	}
	feedURL := strings.TrimSpace(body.FeedURL)
	if _, err := netsec.ValidateHTTPURL(feedURL, s.allowPrivateFeeds); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid or disallowed feed URL"})
		return
	}

	now := time.Now().UnixMilli()
	if _, err := s.store.UpsertSubscriptionLWW(r.Context(), feedURL, now, false, now); err != nil {
		slog.Error("upsert subscription failed", "err", err)
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "internal server error"})
		return
	}
	if err := s.poller.RefreshFeed(r.Context(), feedURL); err != nil {
		slog.Warn("subscribe feed fetch failed", "feedUrl", feedURL, "err", err)
		if errors.Is(err, netsec.ErrBlockedAddress) || errors.Is(err, netsec.ErrDisallowedScheme) {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": "disallowed feed URL"})
			return
		}
		writeJSON(w, http.StatusBadGateway, map[string]string{"error": "failed to fetch podcast feed"})
		return
	}
	pod, _ := s.store.GetPodcast(r.Context(), feedURL)
	writeJSON(w, http.StatusCreated, pod)
}

func (s *Server) handleUnsubscribePodcast(w http.ResponseWriter, r *http.Request) {
	feedURL := strings.TrimSpace(r.URL.Query().Get("feedUrl"))
	if feedURL == "" {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "feedUrl query parameter is required"})
		return
	}
	now := time.Now().UnixMilli()
	if _, err := s.store.UpsertSubscriptionLWW(r.Context(), feedURL, 0, true, now); err != nil {
		slog.Error("unsubscribe failed", "err", err)
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "internal server error"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]bool{"unsubscribed": true})
}

func (s *Server) handleRefreshPodcasts(w http.ResponseWriter, r *http.Request) {
	feedURL := strings.TrimSpace(r.URL.Query().Get("feedUrl"))
	if feedURL != "" {
		if err := s.poller.RefreshFeed(r.Context(), feedURL); err != nil {
			slog.Warn("refresh single feed failed", "feedUrl", feedURL, "err", err)
			writeJSON(w, http.StatusBadGateway, map[string]string{"error": "failed to refresh feed"})
			return
		}
		writeJSON(w, http.StatusOK, map[string]int{"refreshed": 1})
		return
	}
	count := s.poller.RefreshAll(r.Context())
	writeJSON(w, http.StatusOK, map[string]int{"refreshed": count})
}

func (s *Server) handlePreviewPodcast(w http.ResponseWriter, r *http.Request) {
	feedURL := strings.TrimSpace(r.URL.Query().Get("feedUrl"))
	if feedURL == "" {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "feedUrl is required"})
		return
	}
	if _, err := netsec.ValidateHTTPURL(feedURL, s.allowPrivateFeeds); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid or disallowed feed URL"})
		return
	}
	parsed, finalURL, err := s.poller.FetchPreview(r.Context(), feedURL)
	if err != nil {
		slog.Warn("preview fetch failed", "feedUrl", feedURL, "err", err)
		if errors.Is(err, netsec.ErrBlockedAddress) || errors.Is(err, netsec.ErrDisallowedScheme) {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": "disallowed feed URL"})
			return
		}
		writeJSON(w, http.StatusBadGateway, map[string]string{"error": "failed to load podcast preview"})
		return
	}
	eps := parsed.Episodes
	if len(eps) > 40 {
		eps = eps[:40]
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"feedUrl":     finalURL,
		"title":       parsed.Title,
		"author":      parsed.Author,
		"description": parsed.Description,
		"artworkUrl":  parsed.ArtworkURL,
		"websiteUrl":  parsed.WebsiteURL,
		"episodes":    eps,
	})
}

func (s *Server) handleSearch(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query().Get("q")
	results, err := s.poller.SearchItunes(r.Context(), q)
	if err != nil {
		slog.Warn("iTunes search failed", "err", err)
		writeJSON(w, http.StatusBadGateway, map[string]string{"error": "podcast search failed"})
		return
	}
	writeJSON(w, http.StatusOK, results)
}

func (s *Server) handleNewReleases(w http.ResponseWriter, r *http.Request) {
	days := 14
	if raw := r.URL.Query().Get("days"); raw != "" {
		if parsed, err := strconv.Atoi(raw); err == nil && parsed >= 0 {
			days = parsed
		}
	}
	var cutoff int64
	if days > 0 {
		cutoff = time.Now().Add(-time.Duration(days) * 24 * time.Hour).UnixMilli()
	}
	eps, err := s.store.ListNewReleases(r.Context(), cutoff)
	if err != nil {
		slog.Error("list new releases failed", "err", err)
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "internal server error"})
		return
	}
	if eps == nil {
		eps = []db.Episode{}
	}
	writeJSON(w, http.StatusOK, eps)
}

func (s *Server) handleInProgress(w http.ResponseWriter, r *http.Request) {
	eps, err := s.store.ListInProgress(r.Context())
	if err != nil {
		slog.Error("list in-progress failed", "err", err)
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "internal server error"})
		return
	}
	if eps == nil {
		eps = []db.Episode{}
	}
	writeJSON(w, http.StatusOK, eps)
}

func (s *Server) handleListEpisodes(w http.ResponseWriter, r *http.Request) {
	feedURL := strings.TrimSpace(r.URL.Query().Get("feedUrl"))
	if feedURL == "" {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "feedUrl is required"})
		return
	}
	eps, err := s.store.ListEpisodesForPodcast(r.Context(), feedURL)
	if err != nil {
		slog.Error("list episodes failed", "err", err)
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "internal server error"})
		return
	}
	if eps == nil {
		eps = []db.Episode{}
	}
	writeJSON(w, http.StatusOK, eps)
}

func (s *Server) handleUpdateEpisodeState(w http.ResponseWriter, r *http.Request) {
	var st db.EpisodeState
	if err := json.NewDecoder(io.LimitReader(r.Body, 16384)).Decode(&st); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid episode state"})
		return
	}
	if st.UpdatedAt <= 0 {
		st.UpdatedAt = time.Now().UnixMilli()
	}
	if st.IsCompleted && st.CompletedAt == nil {
		now := st.UpdatedAt
		st.CompletedAt = &now
	}
	applied, err := s.store.UpsertEpisodeStateLWW(r.Context(), st)
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid episode state"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"applied": applied, "updatedAt": st.UpdatedAt})
}

func (s *Server) handleMarkAllPlayed(w http.ResponseWriter, r *http.Request) {
	var body struct {
		FeedURL         string `json:"feedUrl"`
		UpToPublishedAt int64  `json:"upToPublishedAt"`
	}
	_ = json.NewDecoder(io.LimitReader(r.Body, 4096)).Decode(&body)
	count, err := s.store.MarkAllPlayed(r.Context(), strings.TrimSpace(body.FeedURL), body.UpToPublishedAt, time.Now().UnixMilli())
	if err != nil {
		slog.Error("mark all played failed", "err", err)
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "internal server error"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]int64{"marked": count})
}

func (s *Server) handleGetQueue(w http.ResponseWriter, r *http.Request) {
	q, err := s.store.GetQueue(r.Context())
	if err != nil {
		slog.Error("get queue failed", "err", err)
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "internal server error"})
		return
	}
	resolved := make([]db.Episode, 0, len(q.Items))
	for _, entry := range q.Items {
		if ep, err := s.store.GetEpisode(r.Context(), entry.FeedURL, entry.GUID); err == nil && ep != nil {
			resolved = append(resolved, *ep)
		}
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"updatedAt": q.UpdatedAt,
		"items":     q.Items,
		"episodes":  resolved,
	})
}

func (s *Server) handlePutQueue(w http.ResponseWriter, r *http.Request) {
	var body db.QueueState
	if err := json.NewDecoder(io.LimitReader(r.Body, 1<<20)).Decode(&body); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid queue payload"})
		return
	}
	if body.UpdatedAt <= 0 {
		body.UpdatedAt = time.Now().UnixMilli()
	}
	applied, err := s.store.SetQueueLWW(r.Context(), body.Items, body.UpdatedAt)
	if err != nil {
		slog.Error("put queue failed", "err", err)
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "internal server error"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"applied": applied, "updatedAt": body.UpdatedAt})
}

func (s *Server) handleImportOPML(w http.ResponseWriter, r *http.Request) {
	entries, err := rss.ParseOPML(io.LimitReader(r.Body, 5<<20))
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid OPML file"})
		return
	}
	now := time.Now().UnixMilli()
	imported := 0
	for _, e := range entries {
		if _, err := netsec.ValidateHTTPURL(e.FeedURL, s.allowPrivateFeeds); err != nil {
			continue
		}
		if active, err := s.store.UpsertSubscriptionLWW(r.Context(), e.FeedURL, now, false, now); err == nil && active {
			imported++
		}
	}
	go func() {
		bgCtx, cancel := context.WithTimeout(context.Background(), 3*time.Minute)
		defer cancel()
		s.poller.RefreshAll(bgCtx)
	}()
	writeJSON(w, http.StatusOK, map[string]int{"imported": imported, "total": len(entries)})
}

func (s *Server) handleExportOPML(w http.ResponseWriter, r *http.Request) {
	podcasts, err := s.store.ListActivePodcasts(r.Context())
	if err != nil {
		slog.Error("export OPML failed", "err", err)
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "internal server error"})
		return
	}
	w.Header().Set("Content-Type", "text/x-opml; charset=utf-8")
	w.Header().Set("Content-Disposition", `attachment; filename="podde-subscriptions.opml"`)
	_ = rss.ExportOPML(podcasts, w)
}

// handleStreamAudio proxies audio strictly for known episodes in SQLite using the SSRF-safe client.
// Never forwards Cookie or Authorization headers upstream; preserves Range headers for browser seeking.
func (s *Server) handleStreamAudio(w http.ResponseWriter, r *http.Request) {
	feedURL := strings.TrimSpace(r.URL.Query().Get("feedUrl"))
	guid := strings.TrimSpace(r.URL.Query().Get("guid"))
	if feedURL == "" || guid == "" {
		http.Error(w, "missing feedUrl or guid", http.StatusBadRequest)
		return
	}
	ep, err := s.store.GetEpisode(r.Context(), feedURL, guid)
	if err != nil || ep == nil || ep.AudioURL == "" {
		http.Error(w, "episode not found", http.StatusNotFound)
		return
	}
	if _, err := netsec.ValidateHTTPURL(ep.AudioURL, s.allowPrivateFeeds); err != nil {
		http.Error(w, "disallowed upstream audio URL", http.StatusBadRequest)
		return
	}

	// Build a clean outbound request: NEVER copy Cookie or Authorization headers from client request
	upstreamReq, err := http.NewRequestWithContext(r.Context(), http.MethodGet, ep.AudioURL, nil)
	if err != nil {
		http.Error(w, "invalid upstream audio url", http.StatusBadGateway)
		return
	}
	upstreamReq.Header.Set("User-Agent", "PoddeServer/0.3")
	if rng := r.Header.Get("Range"); rng != "" {
		upstreamReq.Header.Set("Range", rng)
	}

	resp, err := s.streamClient.Do(upstreamReq)
	if err != nil {
		slog.Warn("stream upstream failed", "feedUrl", feedURL, "err", err)
		if errors.Is(err, netsec.ErrBlockedAddress) || errors.Is(err, netsec.ErrDisallowedScheme) {
			http.Error(w, "disallowed upstream audio URL", http.StatusBadRequest)
			return
		}
		http.Error(w, "upstream audio unavailable", http.StatusBadGateway)
		return
	}
	defer resp.Body.Close()

	for _, hdr := range []string{"Content-Type", "Content-Length", "Content-Range", "Accept-Ranges"} {
		if v := resp.Header.Get(hdr); v != "" {
			w.Header().Set(hdr, v)
		}
	}
	w.WriteHeader(resp.StatusCode)
	_, _ = io.Copy(w, resp.Body)
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}
