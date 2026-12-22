package db

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"

	_ "modernc.org/sqlite"
)

const InProgressThresholdMs = 5_000

type Podcast struct {
	FeedURL        string `json:"feedUrl"`
	Title          string `json:"title"`
	Author         string `json:"author"`
	Description    string `json:"description"`
	ArtworkURL     string `json:"artworkUrl"`
	WebsiteURL     string `json:"websiteUrl"`
	ETag           string `json:"-"`
	LastModified   string `json:"-"`
	SubscribedAt   int64  `json:"subscribedAt"`
	UnsubscribedAt *int64 `json:"unsubscribedAt,omitempty"`
	LastSyncedAt   int64  `json:"lastSyncedAt"`
	UpdatedAt      int64  `json:"updatedAt"`
	UnplayedCount  int    `json:"unplayedCount,omitempty"`
	TotalEpisodes  int    `json:"totalEpisodes,omitempty"`
}

type Episode struct {
	FeedURL            string `json:"feedUrl"`
	GUID               string `json:"guid"`
	PodcastTitle       string `json:"podcastTitle,omitempty"`
	PodcastArtworkURL  string `json:"podcastArtworkUrl,omitempty"`
	Title              string `json:"title"`
	DescriptionHTML    string `json:"descriptionHtml"`
	AudioURL           string `json:"audioUrl"`
	MimeType           string `json:"mimeType"`
	AudioSizeBytes     int64  `json:"audioSizeBytes"`
	ArtworkURL         string `json:"artworkUrl"`
	PublishedAt        int64  `json:"publishedAt"`
	DurationMs         int64  `json:"durationMs"`
	PlaybackPositionMs int64  `json:"playbackPositionMs"`
	LastPlayedAt       *int64 `json:"lastPlayedAt,omitempty"`
	IsCompleted        bool   `json:"isCompleted"`
	CompletedAt        *int64 `json:"completedAt,omitempty"`
	IsArchived         bool   `json:"isArchived"`
	StateUpdatedAt     int64  `json:"updatedAt"`
}

type EpisodeState struct {
	FeedURL            string `json:"feedUrl"`
	GUID               string `json:"guid"`
	PlaybackPositionMs int64  `json:"playbackPositionMs"`
	IsCompleted        bool   `json:"isCompleted"`
	CompletedAt        *int64 `json:"completedAt,omitempty"`
	IsArchived         bool   `json:"isArchived"`
	LastPlayedAt       *int64 `json:"lastPlayedAt,omitempty"`
	UpdatedAt          int64  `json:"updatedAt"`
}

type QueueEntry struct {
	FeedURL string `json:"feedUrl"`
	GUID    string `json:"guid"`
}

type QueueState struct {
	Items     []QueueEntry `json:"items"`
	UpdatedAt int64        `json:"updatedAt"`
}

type Store struct {
	sqlDB *sql.DB
}

func Open(path string) (*Store, error) {
	dsn := path
	if path != ":memory:" && !strings.HasPrefix(path, "file:") {
		dsn = fmt.Sprintf("file:%s?_pragma=busy_timeout(5000)&_pragma=journal_mode(WAL)&_pragma=foreign_keys(ON)", path)
	}
	conn, err := sql.Open("sqlite", dsn)
	if err != nil {
		return nil, fmt.Errorf("open sqlite: %w", err)
	}
	// Single writer pool avoids SQLITE_BUSY under concurrent sync/poller goroutines
	conn.SetMaxOpenConns(1)

	store := &Store{sqlDB: conn}
	if err := store.migrate(); err != nil {
		_ = conn.Close()
		return nil, err
	}
	return store, nil
}

func (s *Store) Close() error {
	return s.sqlDB.Close()
}

func (s *Store) migrate() error {
	const schema = `
CREATE TABLE IF NOT EXISTS podcasts (
	feed_url TEXT PRIMARY KEY,
	title TEXT NOT NULL DEFAULT '',
	author TEXT NOT NULL DEFAULT '',
	description TEXT NOT NULL DEFAULT '',
	artwork_url TEXT NOT NULL DEFAULT '',
	website_url TEXT NOT NULL DEFAULT '',
	etag TEXT NOT NULL DEFAULT '',
	last_modified TEXT NOT NULL DEFAULT '',
	subscribed_at INTEGER NOT NULL DEFAULT 0,
	unsubscribed_at INTEGER,
	last_synced_at INTEGER NOT NULL DEFAULT 0,
	updated_at INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS episodes (
	feed_url TEXT NOT NULL,
	guid TEXT NOT NULL,
	title TEXT NOT NULL DEFAULT '',
	description_html TEXT NOT NULL DEFAULT '',
	audio_url TEXT NOT NULL DEFAULT '',
	mime_type TEXT NOT NULL DEFAULT 'audio/mpeg',
	audio_size_bytes INTEGER NOT NULL DEFAULT 0,
	artwork_url TEXT NOT NULL DEFAULT '',
	published_at INTEGER NOT NULL DEFAULT 0,
	duration_ms INTEGER NOT NULL DEFAULT 0,
	PRIMARY KEY (feed_url, guid),
	FOREIGN KEY (feed_url) REFERENCES podcasts(feed_url) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_episodes_published ON episodes(published_at DESC);

CREATE TABLE IF NOT EXISTS episode_states (
	feed_url TEXT NOT NULL,
	guid TEXT NOT NULL,
	playback_position_ms INTEGER NOT NULL DEFAULT 0,
	is_completed INTEGER NOT NULL DEFAULT 0,
	completed_at INTEGER,
	is_archived INTEGER NOT NULL DEFAULT 0,
	last_played_at INTEGER,
	updated_at INTEGER NOT NULL DEFAULT 0,
	PRIMARY KEY (feed_url, guid)
);
CREATE INDEX IF NOT EXISTS idx_episode_states_updated ON episode_states(updated_at);

CREATE TABLE IF NOT EXISTS queue_state (
	id INTEGER PRIMARY KEY CHECK (id = 1),
	items_json TEXT NOT NULL DEFAULT '[]',
	updated_at INTEGER NOT NULL DEFAULT 0
);
INSERT OR IGNORE INTO queue_state (id, items_json, updated_at) VALUES (1, '[]', 0);

CREATE TABLE IF NOT EXISTS sessions (
	token_hash TEXT PRIMARY KEY,
	expires_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_sessions_expires ON sessions(expires_at);
`
	_, err := s.sqlDB.Exec(schema)
	return err
}

func (s *Store) UpsertSubscriptionLWW(ctx context.Context, feedURL string, subscribedAt int64, deleted bool, updatedAt int64) (bool, error) {
	feedURL = strings.TrimSpace(feedURL)
	if feedURL == "" {
		return false, errors.New("feedUrl is required")
	}
	if updatedAt <= 0 {
		updatedAt = time.Now().UnixMilli()
	}

	var existingUpdatedAt int64
	err := s.sqlDB.QueryRowContext(ctx, `SELECT updated_at FROM podcasts WHERE feed_url = ?`, feedURL).Scan(&existingUpdatedAt)
	if err != nil && !errors.Is(err, sql.ErrNoRows) {
		return false, err
	}
	if err == nil && updatedAt < existingUpdatedAt {
		return false, nil
	}

	var unsub any
	if deleted {
		unsub = updatedAt
	} else {
		unsub = nil
	}
	if subscribedAt <= 0 {
		subscribedAt = updatedAt
	}

	_, err = s.sqlDB.ExecContext(ctx, `
		INSERT INTO podcasts (feed_url, title, subscribed_at, unsubscribed_at, updated_at)
		VALUES (?, ?, ?, ?, ?)
		ON CONFLICT(feed_url) DO UPDATE SET
			subscribed_at = CASE WHEN excluded.unsubscribed_at IS NULL AND podcasts.unsubscribed_at IS NOT NULL THEN excluded.subscribed_at ELSE podcasts.subscribed_at END,
			unsubscribed_at = excluded.unsubscribed_at,
			updated_at = excluded.updated_at
	`, feedURL, feedURL, subscribedAt, unsub, updatedAt)
	if err != nil {
		return false, err
	}
	return !deleted, nil
}

func (s *Store) UpdatePodcastMetadata(ctx context.Context, p Podcast) error {
	_, err := s.sqlDB.ExecContext(ctx, `
		UPDATE podcasts
		SET title = CASE WHEN ? != '' THEN ? ELSE title END,
		    author = CASE WHEN ? != '' THEN ? ELSE author END,
		    description = CASE WHEN ? != '' THEN ? ELSE description END,
		    artwork_url = CASE WHEN ? != '' THEN ? ELSE artwork_url END,
		    website_url = CASE WHEN ? != '' THEN ? ELSE website_url END,
		    etag = CASE WHEN ? != '' THEN ? ELSE etag END,
		    last_modified = CASE WHEN ? != '' THEN ? ELSE last_modified END,
		    last_synced_at = ?
		WHERE feed_url = ?
	`,
		p.Title, p.Title,
		p.Author, p.Author,
		p.Description, p.Description,
		p.ArtworkURL, p.ArtworkURL,
		p.WebsiteURL, p.WebsiteURL,
		p.ETag, p.ETag,
		p.LastModified, p.LastModified,
		p.LastSyncedAt,
		p.FeedURL,
	)
	return err
}

func (s *Store) UpsertEpisodes(ctx context.Context, feedURL string, episodes []Episode) error {
	if len(episodes) == 0 {
		return nil
	}
	tx, err := s.sqlDB.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()

	stmt, err := tx.PrepareContext(ctx, `
		INSERT INTO episodes (feed_url, guid, title, description_html, audio_url, mime_type, audio_size_bytes, artwork_url, published_at, duration_ms)
		VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
		ON CONFLICT(feed_url, guid) DO UPDATE SET
			title = excluded.title,
			description_html = excluded.description_html,
			audio_url = excluded.audio_url,
			mime_type = excluded.mime_type,
			audio_size_bytes = CASE WHEN excluded.audio_size_bytes > 0 THEN excluded.audio_size_bytes ELSE episodes.audio_size_bytes END,
			artwork_url = CASE WHEN excluded.artwork_url != '' THEN excluded.artwork_url ELSE episodes.artwork_url END,
			published_at = excluded.published_at,
			duration_ms = CASE WHEN episodes.duration_ms <= 0 AND excluded.duration_ms > 0 THEN excluded.duration_ms ELSE episodes.duration_ms END
	`)
	if err != nil {
		return err
	}
	defer stmt.Close()

	for _, ep := range episodes {
		if _, err := stmt.ExecContext(ctx,
			feedURL, ep.GUID, ep.Title, ep.DescriptionHTML, ep.AudioURL,
			ep.MimeType, ep.AudioSizeBytes, ep.ArtworkURL, ep.PublishedAt, ep.DurationMs,
		); err != nil {
			return err
		}
	}
	return tx.Commit()
}

func (s *Store) ListActivePodcasts(ctx context.Context) ([]Podcast, error) {
	rows, err := s.sqlDB.QueryContext(ctx, `
		SELECT p.feed_url, p.title, p.author, p.description, p.artwork_url, p.website_url,
		       p.etag, p.last_modified, p.subscribed_at, p.unsubscribed_at, p.last_synced_at, p.updated_at,
		       (SELECT COUNT(*) FROM episodes e
		        LEFT JOIN episode_states es ON e.feed_url = es.feed_url AND e.guid = es.guid
		        WHERE e.feed_url = p.feed_url
		          AND COALESCE(es.is_completed, 0) = 0
		          AND COALESCE(es.is_archived, 0) = 0) AS unplayed_count,
		       (SELECT COUNT(*) FROM episodes e WHERE e.feed_url = p.feed_url) AS total_episodes
		FROM podcasts p
		WHERE p.unsubscribed_at IS NULL
		ORDER BY LOWER(p.title) ASC
	`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var result []Podcast
	for rows.Next() {
		var p Podcast
		var unsub sql.NullInt64
		if err := rows.Scan(
			&p.FeedURL, &p.Title, &p.Author, &p.Description, &p.ArtworkURL, &p.WebsiteURL,
			&p.ETag, &p.LastModified, &p.SubscribedAt, &unsub, &p.LastSyncedAt, &p.UpdatedAt,
			&p.UnplayedCount, &p.TotalEpisodes,
		); err != nil {
			return nil, err
		}
		if unsub.Valid {
			v := unsub.Int64
			p.UnsubscribedAt = &v
		}
		result = append(result, p)
	}
	return result, rows.Err()
}

func (s *Store) GetPodcast(ctx context.Context, feedURL string) (*Podcast, error) {
	var p Podcast
	var unsub sql.NullInt64
	err := s.sqlDB.QueryRowContext(ctx, `
		SELECT feed_url, title, author, description, artwork_url, website_url,
		       etag, last_modified, subscribed_at, unsubscribed_at, last_synced_at, updated_at
		FROM podcasts WHERE feed_url = ?
	`, feedURL).Scan(
		&p.FeedURL, &p.Title, &p.Author, &p.Description, &p.ArtworkURL, &p.WebsiteURL,
		&p.ETag, &p.LastModified, &p.SubscribedAt, &unsub, &p.LastSyncedAt, &p.UpdatedAt,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	if unsub.Valid {
		v := unsub.Int64
		p.UnsubscribedAt = &v
	}
	return &p, nil
}

func (s *Store) GetSubscriptionsSince(ctx context.Context, sinceMs int64) ([]Podcast, error) {
	rows, err := s.sqlDB.QueryContext(ctx, `
		SELECT feed_url, title, author, description, artwork_url, website_url,
		       subscribed_at, unsubscribed_at, last_synced_at, updated_at
		FROM podcasts
		WHERE updated_at > ?
		ORDER BY updated_at ASC
	`, sinceMs)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var result []Podcast
	for rows.Next() {
		var p Podcast
		var unsub sql.NullInt64
		if err := rows.Scan(
			&p.FeedURL, &p.Title, &p.Author, &p.Description, &p.ArtworkURL, &p.WebsiteURL,
			&p.SubscribedAt, &unsub, &p.LastSyncedAt, &p.UpdatedAt,
		); err != nil {
			return nil, err
		}
		if unsub.Valid {
			v := unsub.Int64
			p.UnsubscribedAt = &v
		}
		result = append(result, p)
	}
	return result, rows.Err()
}

func (s *Store) UpsertEpisodeStateLWW(ctx context.Context, st EpisodeState) (bool, error) {
	if st.FeedURL == "" || st.GUID == "" {
		return false, errors.New("feedUrl and guid are required")
	}
	if st.UpdatedAt <= 0 {
		st.UpdatedAt = time.Now().UnixMilli()
	}

	var existingUpdated int64
	err := s.sqlDB.QueryRowContext(ctx, `
		SELECT updated_at FROM episode_states WHERE feed_url = ? AND guid = ?
	`, st.FeedURL, st.GUID).Scan(&existingUpdated)
	if err != nil && !errors.Is(err, sql.ErrNoRows) {
		return false, err
	}
	if err == nil && st.UpdatedAt <= existingUpdated {
		return false, nil
	}

	comp := 0
	if st.IsCompleted {
		comp = 1
	}
	arch := 0
	if st.IsArchived {
		arch = 1
	}

	_, err = s.sqlDB.ExecContext(ctx, `
		INSERT INTO episode_states (feed_url, guid, playback_position_ms, is_completed, completed_at, is_archived, last_played_at, updated_at)
		VALUES (?, ?, ?, ?, ?, ?, ?, ?)
		ON CONFLICT(feed_url, guid) DO UPDATE SET
			playback_position_ms = excluded.playback_position_ms,
			is_completed = excluded.is_completed,
			completed_at = excluded.completed_at,
			is_archived = excluded.is_archived,
			last_played_at = excluded.last_played_at,
			updated_at = excluded.updated_at
	`, st.FeedURL, st.GUID, st.PlaybackPositionMs, comp, st.CompletedAt, arch, st.LastPlayedAt, st.UpdatedAt)
	if err != nil {
		return false, err
	}
	return true, nil
}

func (s *Store) GetEpisodeStatesSince(ctx context.Context, sinceMs int64) ([]EpisodeState, error) {
	rows, err := s.sqlDB.QueryContext(ctx, `
		SELECT feed_url, guid, playback_position_ms, is_completed, completed_at, is_archived, last_played_at, updated_at
		FROM episode_states
		WHERE updated_at > ?
		ORDER BY updated_at ASC
	`, sinceMs)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var result []EpisodeState
	for rows.Next() {
		var st EpisodeState
		var comp, arch int
		var compAt, lastPlayed sql.NullInt64
		if err := rows.Scan(
			&st.FeedURL, &st.GUID, &st.PlaybackPositionMs, &comp, &compAt, &arch, &lastPlayed, &st.UpdatedAt,
		); err != nil {
			return nil, err
		}
		st.IsCompleted = comp != 0
		st.IsArchived = arch != 0
		if compAt.Valid {
			v := compAt.Int64
			st.CompletedAt = &v
		}
		if lastPlayed.Valid {
			v := lastPlayed.Int64
			st.LastPlayedAt = &v
		}
		result = append(result, st)
	}
	return result, rows.Err()
}

func (s *Store) ListNewReleases(ctx context.Context, cutoffEpochMs int64) ([]Episode, error) {
	return s.queryEpisodes(ctx, `
		SELECT e.feed_url, e.guid, p.title, p.artwork_url, e.title, e.description_html,
		       e.audio_url, e.mime_type, e.audio_size_bytes, e.artwork_url, e.published_at, e.duration_ms,
		       COALESCE(es.playback_position_ms, 0), es.last_played_at,
		       COALESCE(es.is_completed, 0), es.completed_at, COALESCE(es.is_archived, 0),
		       COALESCE(es.updated_at, 0)
		FROM episodes e
		INNER JOIN podcasts p ON e.feed_url = p.feed_url
		LEFT JOIN episode_states es ON e.feed_url = es.feed_url AND e.guid = es.guid
		WHERE p.unsubscribed_at IS NULL
		  AND COALESCE(es.is_completed, 0) = 0
		  AND COALESCE(es.is_archived, 0) = 0
		  AND COALESCE(es.playback_position_ms, 0) < ?
		  AND e.published_at >= ?
		ORDER BY e.published_at DESC
		LIMIT 200
	`, InProgressThresholdMs, cutoffEpochMs)
}

func (s *Store) ListInProgress(ctx context.Context) ([]Episode, error) {
	return s.queryEpisodes(ctx, `
		SELECT e.feed_url, e.guid, p.title, p.artwork_url, e.title, e.description_html,
		       e.audio_url, e.mime_type, e.audio_size_bytes, e.artwork_url, e.published_at, e.duration_ms,
		       COALESCE(es.playback_position_ms, 0), es.last_played_at,
		       COALESCE(es.is_completed, 0), es.completed_at, COALESCE(es.is_archived, 0),
		       COALESCE(es.updated_at, 0)
		FROM episodes e
		INNER JOIN podcasts p ON e.feed_url = p.feed_url
		INNER JOIN episode_states es ON e.feed_url = es.feed_url AND e.guid = es.guid
		WHERE p.unsubscribed_at IS NULL
		  AND es.playback_position_ms >= ?
		  AND es.is_completed = 0
		  AND es.is_archived = 0
		ORDER BY COALESCE(es.last_played_at, e.published_at) DESC
		LIMIT 200
	`, InProgressThresholdMs)
}

func (s *Store) ListEpisodesForPodcast(ctx context.Context, feedURL string) ([]Episode, error) {
	return s.queryEpisodes(ctx, `
		SELECT e.feed_url, e.guid, p.title, p.artwork_url, e.title, e.description_html,
		       e.audio_url, e.mime_type, e.audio_size_bytes, e.artwork_url, e.published_at, e.duration_ms,
		       COALESCE(es.playback_position_ms, 0), es.last_played_at,
		       COALESCE(es.is_completed, 0), es.completed_at, COALESCE(es.is_archived, 0),
		       COALESCE(es.updated_at, 0)
		FROM episodes e
		INNER JOIN podcasts p ON e.feed_url = p.feed_url
		LEFT JOIN episode_states es ON e.feed_url = es.feed_url AND e.guid = es.guid
		WHERE e.feed_url = ?
		ORDER BY e.published_at DESC
		LIMIT 300
	`, feedURL)
}

func (s *Store) GetEpisode(ctx context.Context, feedURL, guid string) (*Episode, error) {
	eps, err := s.queryEpisodes(ctx, `
		SELECT e.feed_url, e.guid, p.title, p.artwork_url, e.title, e.description_html,
		       e.audio_url, e.mime_type, e.audio_size_bytes, e.artwork_url, e.published_at, e.duration_ms,
		       COALESCE(es.playback_position_ms, 0), es.last_played_at,
		       COALESCE(es.is_completed, 0), es.completed_at, COALESCE(es.is_archived, 0),
		       COALESCE(es.updated_at, 0)
		FROM episodes e
		INNER JOIN podcasts p ON e.feed_url = p.feed_url
		LEFT JOIN episode_states es ON e.feed_url = es.feed_url AND e.guid = es.guid
		WHERE e.feed_url = ? AND e.guid = ?
		LIMIT 1
	`, feedURL, guid)
	if err != nil {
		return nil, err
	}
	if len(eps) == 0 {
		return nil, nil
	}
	return &eps[0], nil
}

func (s *Store) MarkAllPlayed(ctx context.Context, feedURL string, upToPublishedAt int64, nowMs int64) (int64, error) {
	if nowMs <= 0 {
		nowMs = time.Now().UnixMilli()
	}
	var (
		res sql.Result
		err error
	)
	switch {
	case feedURL != "" && upToPublishedAt > 0:
		res, err = s.sqlDB.ExecContext(ctx, `
			INSERT INTO episode_states (feed_url, guid, playback_position_ms, is_completed, completed_at, is_archived, updated_at)
			SELECT e.feed_url, e.guid, 0, 1, ?, COALESCE(es.is_archived, 0), ?
			FROM episodes e
			LEFT JOIN episode_states es ON e.feed_url = es.feed_url AND e.guid = es.guid
			WHERE e.feed_url = ? AND e.published_at <= ? AND COALESCE(es.is_completed, 0) = 0
			ON CONFLICT(feed_url, guid) DO UPDATE SET
				playback_position_ms = 0,
				is_completed = 1,
				completed_at = COALESCE(episode_states.completed_at, excluded.completed_at),
				updated_at = excluded.updated_at
		`, nowMs, nowMs, feedURL, upToPublishedAt)
	case feedURL != "":
		res, err = s.sqlDB.ExecContext(ctx, `
			INSERT INTO episode_states (feed_url, guid, playback_position_ms, is_completed, completed_at, is_archived, updated_at)
			SELECT e.feed_url, e.guid, 0, 1, ?, COALESCE(es.is_archived, 0), ?
			FROM episodes e
			LEFT JOIN episode_states es ON e.feed_url = es.feed_url AND e.guid = es.guid
			WHERE e.feed_url = ? AND COALESCE(es.is_completed, 0) = 0
			ON CONFLICT(feed_url, guid) DO UPDATE SET
				playback_position_ms = 0,
				is_completed = 1,
				completed_at = COALESCE(episode_states.completed_at, excluded.completed_at),
				updated_at = excluded.updated_at
		`, nowMs, nowMs, feedURL)
	default:
		res, err = s.sqlDB.ExecContext(ctx, `
			INSERT INTO episode_states (feed_url, guid, playback_position_ms, is_completed, completed_at, is_archived, updated_at)
			SELECT e.feed_url, e.guid, 0, 1, ?, COALESCE(es.is_archived, 0), ?
			FROM episodes e
			INNER JOIN podcasts p ON e.feed_url = p.feed_url
			LEFT JOIN episode_states es ON e.feed_url = es.feed_url AND e.guid = es.guid
			WHERE p.unsubscribed_at IS NULL AND COALESCE(es.is_completed, 0) = 0
			ON CONFLICT(feed_url, guid) DO UPDATE SET
				playback_position_ms = 0,
				is_completed = 1,
				completed_at = COALESCE(episode_states.completed_at, excluded.completed_at),
				updated_at = excluded.updated_at
		`, nowMs, nowMs)
	}
	if err != nil {
		return 0, err
	}
	return res.RowsAffected()
}

func (s *Store) GetQueue(ctx context.Context) (QueueState, error) {
	var itemsJSON string
	var updatedAt int64
	err := s.sqlDB.QueryRowContext(ctx, `SELECT items_json, updated_at FROM queue_state WHERE id = 1`).Scan(&itemsJSON, &updatedAt)
	if err != nil {
		return QueueState{}, err
	}
	var items []QueueEntry
	if err := json.Unmarshal([]byte(itemsJSON), &items); err != nil {
		items = []QueueEntry{}
	}
	if items == nil {
		items = []QueueEntry{}
	}
	return QueueState{Items: items, UpdatedAt: updatedAt}, nil
}

func (s *Store) SetQueueLWW(ctx context.Context, items []QueueEntry, updatedAt int64) (bool, error) {
	if updatedAt <= 0 {
		updatedAt = time.Now().UnixMilli()
	}
	current, err := s.GetQueue(ctx)
	if err != nil {
		return false, err
	}
	if updatedAt <= current.UpdatedAt {
		return false, nil
	}
	if items == nil {
		items = []QueueEntry{}
	}
	raw, err := json.Marshal(items)
	if err != nil {
		return false, err
	}
	_, err = s.sqlDB.ExecContext(ctx, `UPDATE queue_state SET items_json = ?, updated_at = ? WHERE id = 1`, string(raw), updatedAt)
	return err == nil, err
}

func (s *Store) CreateSession(ctx context.Context, tokenHash string, expiresAtMs int64) error {
	now := time.Now().UnixMilli()
	_, _ = s.sqlDB.ExecContext(ctx, `DELETE FROM sessions WHERE expires_at <= ?`, now)
	_, err := s.sqlDB.ExecContext(ctx, `INSERT OR REPLACE INTO sessions (token_hash, expires_at) VALUES (?, ?)`, tokenHash, expiresAtMs)
	return err
}

func (s *Store) ValidateSession(ctx context.Context, tokenHash string, nowMs int64) (bool, error) {
	var expiresAt int64
	err := s.sqlDB.QueryRowContext(ctx, `SELECT expires_at FROM sessions WHERE token_hash = ?`, tokenHash).Scan(&expiresAt)
	if errors.Is(err, sql.ErrNoRows) {
		return false, nil
	}
	if err != nil {
		return false, err
	}
	if expiresAt <= nowMs {
		_, _ = s.sqlDB.ExecContext(ctx, `DELETE FROM sessions WHERE token_hash = ?`, tokenHash)
		return false, nil
	}
	return true, nil
}

func (s *Store) DeleteSession(ctx context.Context, tokenHash string) error {
	_, err := s.sqlDB.ExecContext(ctx, `DELETE FROM sessions WHERE token_hash = ?`, tokenHash)
	return err
}

func (s *Store) queryEpisodes(ctx context.Context, query string, args ...any) ([]Episode, error) {
	rows, err := s.sqlDB.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var result []Episode
	for rows.Next() {
		var ep Episode
		var lastPlayed, compAt sql.NullInt64
		var comp, arch int
		if err := rows.Scan(
			&ep.FeedURL, &ep.GUID, &ep.PodcastTitle, &ep.PodcastArtworkURL, &ep.Title, &ep.DescriptionHTML,
			&ep.AudioURL, &ep.MimeType, &ep.AudioSizeBytes, &ep.ArtworkURL, &ep.PublishedAt, &ep.DurationMs,
			&ep.PlaybackPositionMs, &lastPlayed, &comp, &compAt, &arch, &ep.StateUpdatedAt,
		); err != nil {
			return nil, err
		}
		ep.IsCompleted = comp != 0
		ep.IsArchived = arch != 0
		if lastPlayed.Valid {
			v := lastPlayed.Int64
			ep.LastPlayedAt = &v
		}
		if compAt.Valid {
			v := compAt.Int64
			ep.CompletedAt = &v
		}
		if ep.ArtworkURL == "" {
			ep.ArtworkURL = ep.PodcastArtworkURL
		}
		result = append(result, ep)
	}
	return result, rows.Err()
}
