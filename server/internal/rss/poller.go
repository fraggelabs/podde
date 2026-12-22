package rss

import (
	"context"
	"encoding/json"
	"encoding/xml"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"

	"github.com/fraggelabs/podde/server/internal/db"
	"github.com/fraggelabs/podde/server/internal/netsec"
)

type SearchResult struct {
	CollectionID int64  `json:"collectionId"`
	Title        string `json:"title"`
	Author       string `json:"author"`
	FeedURL      string `json:"feedUrl"`
	ArtworkURL   string `json:"artworkUrl"`
	PrimaryGenre string `json:"primaryGenre"`
}

type OpmlEntry struct {
	Title      string
	FeedURL    string
	WebsiteURL string
}

type Poller struct {
	store             *db.Store
	httpClient        *http.Client
	interval          time.Duration
	allowPrivateFeeds bool
}

func NewPoller(store *db.Store, interval time.Duration, allowPrivateFeeds bool) *Poller {
	return &Poller{
		store:             store,
		interval:          interval,
		allowPrivateFeeds: allowPrivateFeeds,
		httpClient:        netsec.NewSafeHTTPClient(30*time.Second, allowPrivateFeeds),
	}
}

func (p *Poller) HTTPClient() *http.Client {
	return p.httpClient
}

func (p *Poller) Start(ctx context.Context) {
	go func() {
		// Initial delayed refresh so server starts instantly
		timer := time.NewTimer(15 * time.Second)
		defer timer.Stop()

		for {
			select {
			case <-ctx.Done():
				return
			case <-timer.C:
				p.RefreshAll(ctx)
				timer.Reset(p.interval)
			}
		}
	}()
}

func (p *Poller) RefreshAll(ctx context.Context) int {
	podcasts, err := p.store.ListActivePodcasts(ctx)
	if err != nil {
		slog.Warn("poller failed to list podcasts", "err", err)
		return 0
	}

	sem := make(chan struct{}, 4)
	var wg sync.WaitGroup
	var mu sync.Mutex
	refreshed := 0

	for _, pod := range podcasts {
		wg.Add(1)
		go func(podcast db.Podcast) {
			defer wg.Done()
			select {
			case sem <- struct{}{}:
				defer func() { <-sem }()
			case <-ctx.Done():
				return
			}
			if err := p.RefreshFeed(ctx, podcast.FeedURL); err != nil {
				slog.Debug("feed refresh failed", "feedUrl", podcast.FeedURL, "err", err)
				return
			}
			mu.Lock()
			refreshed++
			mu.Unlock()
		}(pod)
	}
	wg.Wait()
	return refreshed
}

func (p *Poller) FetchPreview(ctx context.Context, feedURL string) (*ParsedFeed, string, error) {
	if _, err := netsec.ValidateHTTPURL(feedURL, p.allowPrivateFeeds); err != nil {
		return nil, "", err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, feedURL, nil)
	if err != nil {
		return nil, "", err
	}
	req.Header.Set("User-Agent", "PoddeServer/0.3 (FOSS Podcast Sync)")
	req.Header.Set("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml, */*")

	resp, err := p.httpClient.Do(req)
	if err != nil {
		return nil, "", err
	}
	defer resp.Body.Close()

	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return nil, "", fmt.Errorf("HTTP %d fetching feed", resp.StatusCode)
	}
	finalURL := resp.Request.URL.String()
	parsed, err := ParseFeed(io.LimitReader(resp.Body, 15<<20), finalURL)
	if err != nil {
		return nil, "", err
	}
	return parsed, finalURL, nil
}

func (p *Poller) RefreshFeed(ctx context.Context, feedURL string) error {
	if _, err := netsec.ValidateHTTPURL(feedURL, p.allowPrivateFeeds); err != nil {
		return err
	}
	existing, err := p.store.GetPodcast(ctx, feedURL)
	if err != nil {
		return err
	}

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, feedURL, nil)
	if err != nil {
		return err
	}
	req.Header.Set("User-Agent", "PoddeServer/0.3 (FOSS Podcast Sync)")
	req.Header.Set("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml, */*")
	if existing != nil {
		if existing.ETag != "" {
			req.Header.Set("If-None-Match", existing.ETag)
		}
		if existing.LastModified != "" {
			req.Header.Set("If-Modified-Since", existing.LastModified)
		}
	}

	resp, err := p.httpClient.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()

	now := time.Now().UnixMilli()
	if resp.StatusCode == http.StatusNotModified {
		if existing != nil {
			existing.LastSyncedAt = now
			return p.store.UpdatePodcastMetadata(ctx, *existing)
		}
		return nil
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return fmt.Errorf("HTTP %d fetching %s", resp.StatusCode, feedURL)
	}

	parsed, err := ParseFeed(io.LimitReader(resp.Body, 15<<20), feedURL)
	if err != nil {
		return err
	}

	meta := db.Podcast{
		FeedURL:      feedURL,
		Title:        parsed.Title,
		Author:       parsed.Author,
		Description:  parsed.Description,
		ArtworkURL:   parsed.ArtworkURL,
		WebsiteURL:   parsed.WebsiteURL,
		ETag:         resp.Header.Get("ETag"),
		LastModified: resp.Header.Get("Last-Modified"),
		LastSyncedAt: now,
	}
	if err := p.store.UpdatePodcastMetadata(ctx, meta); err != nil {
		return err
	}

	for i := range parsed.Episodes {
		parsed.Episodes[i].FeedURL = feedURL
		if parsed.Episodes[i].PublishedAt <= 0 {
			parsed.Episodes[i].PublishedAt = now
		}
	}
	return p.store.UpsertEpisodes(ctx, feedURL, parsed.Episodes)
}

func (p *Poller) SearchItunes(ctx context.Context, query string) ([]SearchResult, error) {
	trimmed := strings.TrimSpace(query)
	if trimmed == "" {
		return []SearchResult{}, nil
	}
	endpoint := fmt.Sprintf(
		"https://itunes.apple.com/search?media=podcast&entity=podcast&limit=25&term=%s",
		url.QueryEscape(trimmed),
	)
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "PoddeServer/0.2")

	resp, err := p.httpClient.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()

	var payload struct {
		Results []struct {
			CollectionID   int64  `json:"collectionId"`
			CollectionName string `json:"collectionName"`
			ArtistName     string `json:"artistName"`
			FeedURL        string `json:"feedUrl"`
			ArtworkURL600  string `json:"artworkUrl600"`
			ArtworkURL100  string `json:"artworkUrl100"`
			PrimaryGenre   string `json:"primaryGenreName"`
		} `json:"results"`
	}
	if err := json.NewDecoder(io.LimitReader(resp.Body, 2<<20)).Decode(&payload); err != nil {
		return nil, err
	}

	out := make([]SearchResult, 0, len(payload.Results))
	seenFeeds := make(map[string]struct{}, len(payload.Results))
	for _, r := range payload.Results {
		feedURL := strings.TrimSpace(r.FeedURL)
		if feedURL == "" || strings.TrimSpace(r.CollectionName) == "" {
			continue
		}
		normKey := strings.ToLower(feedURL)
		if _, dup := seenFeeds[normKey]; dup {
			continue
		}
		seenFeeds[normKey] = struct{}{}
		art := r.ArtworkURL600
		if art == "" {
			art = r.ArtworkURL100
		}
		out = append(out, SearchResult{
			CollectionID: r.CollectionID,
			Title:        r.CollectionName,
			Author:       r.ArtistName,
			FeedURL:      feedURL,
			ArtworkURL:   art,
			PrimaryGenre: r.PrimaryGenre,
		})
	}
	return out, nil
}

func ParseOPML(r io.Reader) ([]OpmlEntry, error) {
	dec := xml.NewDecoder(r)
	dec.Strict = false
	dec.Entity = map[string]string{}

	seen := make(map[string]struct{})
	var entries []OpmlEntry

	for {
		tok, err := dec.Token()
		if err == io.EOF {
			break
		}
		if err != nil {
			return nil, err
		}
		start, ok := tok.(xml.StartElement)
		if !ok || !strings.EqualFold(start.Name.Local, "outline") {
			continue
		}
		xmlURL := attrValue(start.Attr, "xmlUrl")
		lower := strings.ToLower(xmlURL)
		if !strings.HasPrefix(lower, "http://") && !strings.HasPrefix(lower, "https://") {
			continue
		}
		if _, dup := seen[xmlURL]; dup {
			continue
		}
		seen[xmlURL] = struct{}{}
		title := attrValue(start.Attr, "title")
		if title == "" {
			title = attrValue(start.Attr, "text")
		}
		if title == "" {
			title = xmlURL
		}
		entries = append(entries, OpmlEntry{
			Title:      title,
			FeedURL:    xmlURL,
			WebsiteURL: attrValue(start.Attr, "htmlUrl"),
		})
	}
	return entries, nil
}

func ExportOPML(podcasts []db.Podcast, w io.Writer) error {
	type opmlOutline struct {
		Type     string        `xml:"type,attr,omitempty"`
		Text     string        `xml:"text,attr"`
		Title    string        `xml:"title,attr,omitempty"`
		XMLURL   string        `xml:"xmlUrl,attr,omitempty"`
		HTMLURL  string        `xml:"htmlUrl,attr,omitempty"`
		Outlines []opmlOutline `xml:"outline,omitempty"`
	}
	type opmlHead struct {
		Title       string `xml:"title"`
		DateCreated string `xml:"dateCreated"`
	}
	type opmlBody struct {
		Outline opmlOutline `xml:"outline"`
	}
	type opmlDoc struct {
		XMLName xml.Name `xml:"opml"`
		Version string   `xml:"version,attr"`
		Head    opmlHead `xml:"head"`
		Body    opmlBody `xml:"body"`
	}

	feeds := make([]opmlOutline, 0, len(podcasts))
	for _, p := range podcasts {
		feeds = append(feeds, opmlOutline{
			Type:    "rss",
			Text:    p.Title,
			Title:   p.Title,
			XMLURL:  p.FeedURL,
			HTMLURL: p.WebsiteURL,
		})
	}

	doc := opmlDoc{
		Version: "2.0",
		Head: opmlHead{
			Title:       "Podde Subscriptions",
			DateCreated: time.Now().UTC().Format(time.RFC1123Z),
		},
		Body: opmlBody{
			Outline: opmlOutline{
				Text:     "feeds",
				Outlines: feeds,
			},
		},
	}
	if _, err := io.WriteString(w, xml.Header); err != nil {
		return err
	}
	enc := xml.NewEncoder(w)
	enc.Indent("", "  ")
	return enc.Encode(doc)
}
