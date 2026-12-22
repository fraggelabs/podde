package rss

import (
	"encoding/xml"
	"errors"
	"io"
	"strconv"
	"strings"
	"time"

	"github.com/fraggelabs/podde/server/internal/db"
)

type ParsedFeed struct {
	Title       string
	Author      string
	Description string
	ArtworkURL  string
	WebsiteURL  string
	Episodes    []db.Episode
}

// ParseFeed parses RSS 2.0 and Atom XML feeds with iTunes and content:encoded support.
func ParseFeed(r io.Reader, fallbackURL string) (*ParsedFeed, error) {
	dec := xml.NewDecoder(r)
	dec.Strict = false
	dec.Entity = map[string]string{} // Explicitly disallow custom XML entity expansion

	for {
		tok, err := dec.Token()
		if errors.Is(err, io.EOF) {
			return nil, errors.New("empty XML feed")
		}
		if err != nil {
			return nil, err
		}
		if start, ok := tok.(xml.StartElement); ok {
			switch strings.ToLower(start.Name.Local) {
			case "rss", "rdf":
				return parseRSS(dec, fallbackURL)
			case "feed":
				return parseAtom(dec, fallbackURL)
			}
		}
	}
}

func parseRSS(dec *xml.Decoder, fallbackURL string) (*ParsedFeed, error) {
	feed := &ParsedFeed{}
	inChannel := false

	for {
		tok, err := dec.Token()
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			return nil, err
		}
		switch t := tok.(type) {
		case xml.StartElement:
			local := strings.ToLower(t.Name.Local)
			space := strings.ToLower(t.Name.Space)
			isItunes := strings.Contains(space, "itunes")

			if local == "channel" {
				inChannel = true
				continue
			}
			if !inChannel {
				continue
			}

			switch {
			case local == "item":
				if len(feed.Episodes) < maxEpisodesPerFeed {
					if ep := parseRSSItem(dec); ep != nil {
						feed.Episodes = append(feed.Episodes, *ep)
					}
				} else {
					skipElement(dec)
				}
			case local == "title" && !isItunes && feed.Title == "":
				feed.Title = readText(dec)
			case local == "author" && (isItunes || feed.Author == ""):
				if txt := readText(dec); txt != "" {
					feed.Author = txt
				}
			case local == "managingeditor" && feed.Author == "":
				feed.Author = readText(dec)
			case local == "description" && !isItunes && feed.Description == "":
				feed.Description = readText(dec)
			case local == "summary" && isItunes && feed.Description == "":
				feed.Description = readText(dec)
			case local == "link" && !isItunes && feed.WebsiteURL == "":
				feed.WebsiteURL = sanitizeHTTPURL(readText(dec))
			case local == "image" && isItunes:
				if href := sanitizeHTTPURL(attrValue(t.Attr, "href")); href != "" {
					feed.ArtworkURL = href
				}
				skipElement(dec)
			case local == "image" && !isItunes:
				if url := sanitizeHTTPURL(readNestedTagText(dec, "url")); url != "" && feed.ArtworkURL == "" {
					feed.ArtworkURL = url
				}
			default:
				skipElement(dec)
			}
		case xml.EndElement:
			if strings.EqualFold(t.Name.Local, "channel") {
				if feed.Title == "" {
					feed.Title = fallbackURL
				}
				return feed, nil
			}
		}
	}

	if feed.Title == "" {
		feed.Title = fallbackURL
	}
	return feed, nil
}

func parseRSSItem(dec *xml.Decoder) *db.Episode {
	var (
		guid, title, desc, contentEncoded, itunesSummary string
		audioURL, artworkURL                             string
		mimeType                                         = "audio/mpeg"
		audioSize, publishedAt, durationMs               int64
	)

	for {
		tok, err := dec.Token()
		if err != nil {
			break
		}
		switch t := tok.(type) {
		case xml.StartElement:
			local := strings.ToLower(t.Name.Local)
			space := strings.ToLower(t.Name.Space)
			isItunes := strings.Contains(space, "itunes")
			isContent := strings.Contains(space, "content")
			isMedia := strings.Contains(space, "media")

			switch {
			case local == "guid":
				guid = readText(dec)
			case local == "title" && title == "":
				title = readText(dec)
			case local == "encoded" && isContent:
				contentEncoded = readText(dec)
			case local == "description" && !isItunes:
				desc = readText(dec)
			case local == "summary" && isItunes:
				itunesSummary = readText(dec)
			case local == "enclosure":
				u := sanitizeHTTPURL(attrValue(t.Attr, "url"))
				mt := attrValue(t.Attr, "type")
				sz, _ := strconv.ParseInt(attrValue(t.Attr, "length"), 10, 64)
				if u != "" && (audioURL == "" || strings.HasPrefix(strings.ToLower(mt), "audio/")) {
					audioURL = u
					if mt != "" {
						mimeType = mt
					}
					audioSize = sz
				}
				skipElement(dec)
			case local == "content" && isMedia:
				u := sanitizeHTTPURL(attrValue(t.Attr, "url"))
				mt := attrValue(t.Attr, "type")
				med := strings.ToLower(attrValue(t.Attr, "medium"))
				if u != "" && audioURL == "" && (med == "audio" || strings.HasPrefix(strings.ToLower(mt), "audio/") || looksLikeAudio(u)) {
					audioURL = u
					if mt != "" {
						mimeType = mt
					}
				}
				skipElement(dec)
			case local == "image" && isItunes:
				if href := sanitizeHTTPURL(attrValue(t.Attr, "href")); href != "" {
					artworkURL = href
				}
				skipElement(dec)
			case local == "pubdate":
				publishedAt = ParseDateMs(readText(dec))
			case local == "duration" && isItunes:
				durationMs = ParseDurationMs(readText(dec))
			default:
				skipElement(dec)
			}
		case xml.EndElement:
			if strings.EqualFold(t.Name.Local, "item") {
				if audioURL == "" {
					return nil
				}
				if guid == "" {
					guid = audioURL
				}
				if title == "" {
					title = "Untitled Episode"
				}
				body := contentEncoded
				if body == "" {
					body = desc
				}
				if body == "" {
					body = itunesSummary
				}
				return &db.Episode{
					GUID:            guid,
					Title:           title,
					DescriptionHTML: body,
					AudioURL:        audioURL,
					MimeType:        mimeType,
					AudioSizeBytes:  audioSize,
					ArtworkURL:      artworkURL,
					PublishedAt:     publishedAt,
					DurationMs:      durationMs,
				}
			}
		}
	}
	return nil
}

func parseAtom(dec *xml.Decoder, fallbackURL string) (*ParsedFeed, error) {
	feed := &ParsedFeed{}

	for {
		tok, err := dec.Token()
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			return nil, err
		}
		switch t := tok.(type) {
		case xml.StartElement:
			local := strings.ToLower(t.Name.Local)
			space := strings.ToLower(t.Name.Space)
			isItunes := strings.Contains(space, "itunes")

			switch {
			case local == "entry":
				if len(feed.Episodes) < maxEpisodesPerFeed {
					if ep := parseAtomEntry(dec); ep != nil {
						feed.Episodes = append(feed.Episodes, *ep)
					}
				} else {
					skipElement(dec)
				}
			case local == "title" && feed.Title == "":
				feed.Title = readText(dec)
			case local == "subtitle" && feed.Description == "":
				feed.Description = readText(dec)
			case local == "logo" || local == "icon":
				if u := sanitizeHTTPURL(readText(dec)); u != "" && (local == "logo" || feed.ArtworkURL == "") {
					feed.ArtworkURL = u
				}
			case local == "image" && isItunes:
				if href := sanitizeHTTPURL(attrValue(t.Attr, "href")); href != "" {
					feed.ArtworkURL = href
				}
				skipElement(dec)
			case local == "author":
				if name := readNestedTagText(dec, "name"); name != "" {
					feed.Author = name
				}
			case local == "link":
				rel := strings.ToLower(attrValue(t.Attr, "rel"))
				href := sanitizeHTTPURL(attrValue(t.Attr, "href"))
				if (rel == "" || rel == "alternate") && href != "" && feed.WebsiteURL == "" {
					feed.WebsiteURL = href
				}
				skipElement(dec)
			default:
				skipElement(dec)
			}
		case xml.EndElement:
			if strings.EqualFold(t.Name.Local, "feed") {
				if feed.Title == "" {
					feed.Title = fallbackURL
				}
				return feed, nil
			}
		}
	}

	if feed.Title == "" {
		feed.Title = fallbackURL
	}
	return feed, nil
}

func parseAtomEntry(dec *xml.Decoder) *db.Episode {
	var (
		id, title, content, summary        string
		audioURL, artworkURL               string
		mimeType                           = "audio/mpeg"
		audioSize, publishedAt, durationMs int64
	)

	for {
		tok, err := dec.Token()
		if err != nil {
			break
		}
		switch t := tok.(type) {
		case xml.StartElement:
			local := strings.ToLower(t.Name.Local)
			space := strings.ToLower(t.Name.Space)
			isItunes := strings.Contains(space, "itunes")

			switch {
			case local == "id":
				id = readText(dec)
			case local == "title" && title == "":
				title = readText(dec)
			case local == "content":
				content = readText(dec)
			case local == "summary":
				summary = readText(dec)
			case local == "published":
				publishedAt = ParseDateMs(readText(dec))
			case local == "updated" && publishedAt == 0:
				publishedAt = ParseDateMs(readText(dec))
			case local == "duration" && isItunes:
				durationMs = ParseDurationMs(readText(dec))
			case local == "image" && isItunes:
				if href := sanitizeHTTPURL(attrValue(t.Attr, "href")); href != "" {
					artworkURL = href
				}
				skipElement(dec)
			case local == "link":
				if strings.EqualFold(attrValue(t.Attr, "rel"), "enclosure") {
					if href := sanitizeHTTPURL(attrValue(t.Attr, "href")); href != "" {
						audioURL = href
						if mt := attrValue(t.Attr, "type"); mt != "" {
							mimeType = mt
						}
						audioSize, _ = strconv.ParseInt(attrValue(t.Attr, "length"), 10, 64)
					}
				}
				skipElement(dec)
			default:
				skipElement(dec)
			}
		case xml.EndElement:
			if strings.EqualFold(t.Name.Local, "entry") {
				if audioURL == "" {
					return nil
				}
				if id == "" {
					id = audioURL
				}
				if title == "" {
					title = "Untitled Episode"
				}
				body := content
				if body == "" {
					body = summary
				}
				return &db.Episode{
					GUID:            id,
					Title:           title,
					DescriptionHTML: body,
					AudioURL:        audioURL,
					MimeType:        mimeType,
					AudioSizeBytes:  audioSize,
					ArtworkURL:      artworkURL,
					PublishedAt:     publishedAt,
					DurationMs:      durationMs,
				}
			}
		}
	}
	return nil
}

func readText(dec *xml.Decoder) string {
	var sb strings.Builder
	depth := 1
	for depth > 0 {
		tok, err := dec.Token()
		if err != nil {
			break
		}
		switch t := tok.(type) {
		case xml.CharData:
			sb.Write(t)
		case xml.StartElement:
			depth++
		case xml.EndElement:
			depth--
		}
	}
	return strings.TrimSpace(sb.String())
}

func readNestedTagText(dec *xml.Decoder, targetLocal string) string {
	val := ""
	depth := 1
	for depth > 0 {
		tok, err := dec.Token()
		if err != nil {
			break
		}
		switch t := tok.(type) {
		case xml.StartElement:
			if depth == 1 && strings.EqualFold(t.Name.Local, targetLocal) {
				val = readText(dec)
			} else {
				depth++
			}
		case xml.EndElement:
			depth--
		}
	}
	return val
}

func skipElement(dec *xml.Decoder) {
	depth := 1
	for depth > 0 {
		tok, err := dec.Token()
		if err != nil {
			break
		}
		switch tok.(type) {
		case xml.StartElement:
			depth++
		case xml.EndElement:
			depth--
		}
	}
}

func attrValue(attrs []xml.Attr, name string) string {
	for _, a := range attrs {
		if strings.EqualFold(a.Name.Local, name) {
			return strings.TrimSpace(a.Value)
		}
	}
	return ""
}

const maxEpisodesPerFeed = 2000

func sanitizeHTTPURL(raw string) string {
	trimmed := strings.TrimSpace(raw)
	lower := strings.ToLower(trimmed)
	if strings.HasPrefix(lower, "http://") || strings.HasPrefix(lower, "https://") {
		return trimmed
	}
	return ""
}

func looksLikeAudio(rawURL string) bool {
	clean := strings.ToLower(strings.Split(rawURL, "?")[0])
	return strings.HasSuffix(clean, ".mp3") || strings.HasSuffix(clean, ".m4a") ||
		strings.HasSuffix(clean, ".aac") || strings.HasSuffix(clean, ".ogg") ||
		strings.HasSuffix(clean, ".opus")
}

func ParseDurationMs(raw string) int64 {
	cleaned := strings.TrimSpace(raw)
	if cleaned == "" {
		return 0
	}
	parts := strings.Split(cleaned, ":")
	switch len(parts) {
	case 1:
		secs, err := strconv.ParseFloat(cleaned, 64)
		if err != nil || secs < 0 {
			return 0
		}
		return int64(secs * 1000)
	case 2:
		mins, err1 := strconv.ParseInt(strings.TrimSpace(parts[0]), 10, 64)
		secs, err2 := strconv.ParseFloat(strings.TrimSpace(parts[1]), 64)
		if err1 != nil || err2 != nil {
			return 0
		}
		return max(0, mins*60_000+int64(secs*1000))
	case 3:
		hrs, err1 := strconv.ParseInt(strings.TrimSpace(parts[0]), 10, 64)
		mins, err2 := strconv.ParseInt(strings.TrimSpace(parts[1]), 10, 64)
		secs, err3 := strconv.ParseFloat(strings.TrimSpace(parts[2]), 64)
		if err1 != nil || err2 != nil || err3 != nil {
			return 0
		}
		return max(0, (hrs*3600+mins*60)*1000+int64(secs*1000))
	default:
		return 0
	}
}

func ParseDateMs(raw string) int64 {
	cleaned := strings.TrimSpace(raw)
	if cleaned == "" {
		return 0
	}
	layouts := []string{
		time.RFC1123Z,
		time.RFC1123,
		time.RFC3339,
		time.RFC3339Nano,
		"Mon, 2 Jan 2006 15:04:05 -0700",
		"Mon, 2 Jan 2006 15:04:05 MST",
		"2 Jan 2006 15:04:05 -0700",
		"2 Jan 2006 15:04:05 MST",
		"Mon, 2 Jan 2006 15:04 -0700",
		"2006-01-02T15:04:05-0700",
	}
	for _, layout := range layouts {
		if parsed, err := time.Parse(layout, cleaned); err == nil {
			return parsed.UnixMilli()
		}
	}
	return 0
}
