package main

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"syscall"
	"time"

	"github.com/fraggelabs/podde/server/internal/api"
	"github.com/fraggelabs/podde/server/internal/auth"
	"github.com/fraggelabs/podde/server/internal/config"
	"github.com/fraggelabs/podde/server/internal/db"
	"github.com/fraggelabs/podde/server/internal/rss"
	podsSync "github.com/fraggelabs/podde/server/internal/sync"
	"github.com/fraggelabs/podde/server/internal/web"
)

func main() {
	logger := slog.New(slog.NewTextHandler(os.Stdout, &slog.HandlerOptions{Level: slog.LevelInfo}))
	slog.SetDefault(logger)

	cfg, err := config.Load()
	if err != nil {
		slog.Error("failed to load config", "err", err)
		os.Exit(1)
	}

	if cfg.APIKeyGenerated {
		slog.Info("generated new PODDE_API_KEY (saved to data/api-key.txt)", "apiKey", cfg.APIKey)
	}

	dbPath := filepath.Join(cfg.DataDir, "podde.db")
	store, err := db.Open(dbPath)
	if err != nil {
		slog.Error("failed to open sqlite database", "path", dbPath, "err", err)
		os.Exit(1)
	}
	defer store.Close()

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	guard := auth.NewGuard(cfg.APIKey)
	poller := rss.NewPoller(store, cfg.SyncInterval)
	poller.Start(ctx)

	syncEngine := podsSync.NewEngine(store, poller)
	handler := api.NewServer(store, guard, poller, syncEngine, web.Handler())

	addr := fmt.Sprintf(":%d", cfg.Port)
	httpServer := &http.Server{
		Addr:              addr,
		Handler:           handler,
		ReadHeaderTimeout: 15 * time.Second,
	}

	go func() {
		slog.Info("podde-server listening", "port", cfg.Port, "dataDir", cfg.DataDir)
		if err := httpServer.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			slog.Error("http server error", "err", err)
			stop()
		}
	}()

	<-ctx.Done()
	slog.Info("shutting down podde-server...")
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	_ = httpServer.Shutdown(shutdownCtx)
}
