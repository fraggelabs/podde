package rss

import (
	"bytes"
	"strings"
	"testing"

	"github.com/fraggelabs/podde/server/internal/db"
)

func TestParseFeed_RSS20AndGuidFallback(t *testing.T) {
	raw := `<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0"
     xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"
     xmlns:content="http://purl.org/rss/1.0/modules/content/">
  <channel>
    <title>Podde Cast</title>
    <link>https://podde.example</link>
    <description>Space stories</description>
    <itunes:author>Alien Host</itunes:author>
    <itunes:image href="https://podde.example/art.jpg" />
    <item>
      <guid>ep-1</guid>
      <title>First Transmission</title>
      <pubDate>Tue, 15 Dec 2026 10:30:00 +0000</pubDate>
      <content:encoded><![CDATA[<p>Rich notes</p>]]></content:encoded>
      <enclosure url="https://cdn.podde.example/1.mp3" length="5000" type="audio/mpeg" />
      <itunes:duration>01:02:03</itunes:duration>
    </item>
    <item>
      <title>No GUID Episode</title>
      <enclosure url="https://cdn.podde.example/2.m4a" type="audio/mp4" />
      <itunes:duration>15:30</itunes:duration>
    </item>
    <item>
      <title>Text Only</title>
    </item>
  </channel>
</rss>`

	feed, err := ParseFeed(strings.NewReader(raw), "https://fallback")
	if err != nil {
		t.Fatalf("ParseFeed failed: %v", err)
	}
	if feed.Title != "Podde Cast" || feed.Author != "Alien Host" || feed.ArtworkURL != "https://podde.example/art.jpg" {
		t.Fatalf("unexpected feed metadata: %+v", feed)
	}
	if len(feed.Episodes) != 2 {
		t.Fatalf("expected 2 episodes, got %d", len(feed.Episodes))
	}
	if feed.Episodes[0].GUID != "ep-1" || feed.Episodes[0].DurationMs != 3_723_000 {
		t.Fatalf("unexpected ep0: %+v", feed.Episodes[0])
	}
	// Missing <guid> falls back to audioUrl
	if feed.Episodes[1].GUID != "https://cdn.podde.example/2.m4a" || feed.Episodes[1].DurationMs != 930_000 {
		t.Fatalf("unexpected ep1: %+v", feed.Episodes[1])
	}
}

func TestParseFeed_Atom(t *testing.T) {
	raw := `<?xml version="1.0" encoding="utf-8"?>
<feed xmlns="http://www.w3.org/2005/Atom" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
  <title>Atom Show</title>
  <author><name>Jane</name></author>
  <logo>https://atom.example/logo.png</logo>
  <entry>
    <id>atom-1</id>
    <title>Atom Ep</title>
    <published>2026-12-20T14:30:00Z</published>
    <link rel="enclosure" href="https://atom.example/1.mp3" type="audio/mpeg" length="1024" />
    <itunes:duration>1800</itunes:duration>
  </entry>
</feed>`

	feed, err := ParseFeed(strings.NewReader(raw), "")
	if err != nil {
		t.Fatalf("ParseFeed atom failed: %v", err)
	}
	if feed.Title != "Atom Show" || feed.Author != "Jane" || len(feed.Episodes) != 1 {
		t.Fatalf("unexpected atom feed: %+v", feed)
	}
	if feed.Episodes[0].DurationMs != 1_800_000 || feed.Episodes[0].PublishedAt <= 0 {
		t.Fatalf("unexpected atom ep: %+v", feed.Episodes[0])
	}
}

func TestOPMLRoundTripAndDeduplication(t *testing.T) {
	podcasts := []db.Podcast{
		{FeedURL: "https://a.example/rss", Title: "Show & One", WebsiteURL: "https://a.example"},
		{FeedURL: "https://b.example/rss", Title: "Show Two"},
	}

	var buf bytes.Buffer
	if err := ExportOPML(podcasts, &buf); err != nil {
		t.Fatalf("ExportOPML failed: %v", err)
	}

	entries, err := ParseOPML(&buf)
	if err != nil {
		t.Fatalf("ParseOPML failed: %v", err)
	}
	if len(entries) != 2 || entries[0].Title != "Show & One" || entries[1].FeedURL != "https://b.example/rss" {
		t.Fatalf("unexpected round-trip entries: %+v", entries)
	}
}
