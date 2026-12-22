package config

import (
	"crypto/rand"
	"encoding/base64"
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

const (
	DefaultPort         = 7633 // P-O-D-D on a phone keypad; avoids common homelab ports
	DefaultSyncInterval = 30 * time.Minute
)

type Config struct {
	Port              int
	DataDir           string
	APIKey            string
	APIKeyGenerated   bool
	APIKeyPath        string
	SyncInterval      time.Duration
	TrustProxy        bool
	AllowPrivateFeeds bool
}

func Load() (Config, error) {
	port := DefaultPort
	if raw := strings.TrimSpace(os.Getenv("PODDE_PORT")); raw != "" {
		parsed, err := strconv.Atoi(raw)
		if err != nil || parsed < 1 || parsed > 65535 {
			return Config{}, fmt.Errorf("invalid PODDE_PORT %q", raw)
		}
		port = parsed
	}

	dataDir := strings.TrimSpace(os.Getenv("PODDE_DATA_DIR"))
	if dataDir == "" {
		dataDir = "./data"
	}
	if err := os.MkdirAll(dataDir, 0o700); err != nil {
		return Config{}, fmt.Errorf("create data dir %q: %w", dataDir, err)
	}

	syncInterval := DefaultSyncInterval
	if raw := strings.TrimSpace(os.Getenv("PODDE_SYNC_INTERVAL")); raw != "" {
		parsed, err := time.ParseDuration(raw)
		if err != nil || parsed < time.Minute {
			return Config{}, fmt.Errorf("invalid PODDE_SYNC_INTERVAL %q (min 1m)", raw)
		}
		syncInterval = parsed
	}

	apiKey := strings.TrimSpace(os.Getenv("PODDE_API_KEY"))
	keyPath := filepath.Join(dataDir, "api-key.txt")
	generated := false
	if apiKey == "" {
		existing, err := os.ReadFile(keyPath)
		if err == nil && strings.TrimSpace(string(existing)) != "" {
			apiKey = strings.TrimSpace(string(existing))
		} else {
			key, err := generateAPIKey()
			if err != nil {
				return Config{}, fmt.Errorf("generate api key: %w", err)
			}
			if err := os.WriteFile(keyPath, []byte(key+"\n"), 0o600); err != nil {
				return Config{}, fmt.Errorf("persist api key: %w", err)
			}
			apiKey = key
			generated = true
		}
	}

	return Config{
		Port:              port,
		DataDir:           dataDir,
		APIKey:            apiKey,
		APIKeyGenerated:   generated,
		APIKeyPath:        keyPath,
		SyncInterval:      syncInterval,
		TrustProxy:        parseBoolEnv("PODDE_TRUST_PROXY"),
		AllowPrivateFeeds: parseBoolEnv("PODDE_ALLOW_PRIVATE_FEEDS"),
	}, nil
}

func parseBoolEnv(name string) bool {
	v := strings.TrimSpace(strings.ToLower(os.Getenv(name)))
	return v == "1" || v == "true" || v == "yes"
}

func generateAPIKey() (string, error) {
	buf := make([]byte, 32)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return "podde_" + base64.RawURLEncoding.EncodeToString(buf), nil
}
