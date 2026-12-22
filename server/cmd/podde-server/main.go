package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strconv"
	"strings"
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
	healthcheck := flag.Bool("healthcheck", false, "run HTTP healthcheck against local podde-server and exit")
	printKey := flag.Bool("print-key", false, "print the configured or generated PODDE_API_KEY and exit")
	flag.Parse()

	if *healthcheck {
		os.Exit(runHealthcheck())
	}

	if *printKey {
		cfg, err := config.Load()
		if err != nil {
			fmt.Fprintf(os.Stderr, "failed to load config: %v\n", err)
			os.Exit(1)
		}
		fmt.Println(cfg.APIKey)
		return
	}

	logger := slog.New(slog.NewTextHandler(os.Stdout, &slog.HandlerOptions{Level: slog.LevelInfo}))
	slog.SetDefault(logger)

	cfg, err := config.Load()
	if err != nil {
		slog.Error("failed to load config", "err", err)
		os.Exit(1)
	}

	if cfg.APIKeyGenerated {
		// Never print plaintext secrets to stdout/Docker logs
		slog.Info("generated new PODDE_API_KEY",
			"path", cfg.APIKeyPath,
			"retrieve", "docker exec podde-server /usr/local/bin/podde-server -print-key",
		)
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

	guard := auth.NewGuard(cfg.APIKey, store, cfg.TrustProxy)
	poller := rss.NewPoller(store, cfg.SyncInterval, cfg.AllowPrivateFeeds)
	poller.Start(ctx)

	syncEngine := podsSync.NewEngine(store, poller)
	handler := api.NewServer(store, guard, poller, syncEngine, web.Handler(), cfg.AllowPrivateFeeds)

	addr := fmt.Sprintf(":%d", cfg.Port)
	httpServer := &http.Server{
		Addr:              addr,
		Handler:           handler,
		ReadHeaderTimeout: 15 * time.Second,
		IdleTimeout:       60 * time.Second,
		MaxHeaderBytes:    1 << 20,
	}

	go func() {
		slog.Info("podde-server listening",
			"port", cfg.Port,
			"dataDir", cfg.DataDir,
			"trustProxy", cfg.TrustProxy,
		)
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

func runHealthcheck() int {
	port := config.DefaultPort
	if raw := strings.TrimSpace(os.Getenv("PODDE_PORT")); raw != "" {
		if parsed, err := strconv.Atoi(raw); err == nil && parsed >= 1 && parsed <= 65535 {
			port = parsed
		}
	}
	client := &http.Client{Timeout: 4 * time.Second}
	resp, err := client.Get(fmt.Sprintf("http://127.0.0.1:%d/api/v1/health", port))
	if err != nil {
		return 1
	}
	defer resp.Body.Close()
	if resp.StatusCode == http.StatusOK {
		return 0
	}
	return 1
}
