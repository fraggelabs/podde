package sync

import (
	"context"
	"time"

	"github.com/fraggelabs/podde/server/internal/db"
)

type SubscriptionDelta struct {
	FeedURL      string `json:"feedUrl"`
	SubscribedAt int64  `json:"subscribedAt"`
	Deleted      bool   `json:"deleted"`
	UpdatedAt    int64  `json:"updatedAt"`
}

type Request struct {
	Since         int64               `json:"since"`
	Subscriptions []SubscriptionDelta `json:"subscriptions"`
	EpisodeStates []db.EpisodeState   `json:"episodeStates"`
	Queue         *db.QueueState      `json:"queue,omitempty"`
}

type Response struct {
	ServerTime    int64               `json:"serverTime"`
	Subscriptions []SubscriptionDelta `json:"subscriptions"`
	EpisodeStates []db.EpisodeState   `json:"episodeStates"`
	Queue         *db.QueueState      `json:"queue,omitempty"`
}

type FeedRefresher interface {
	RefreshFeed(ctx context.Context, feedURL string) error
}

type Engine struct {
	store     *db.Store
	refresher FeedRefresher
}

func NewEngine(store *db.Store, refresher FeedRefresher) *Engine {
	return &Engine{store: store, refresher: refresher}
}

// Sync applies incoming client deltas using Last-Write-Wins and returns
// all server-side deltas strictly newer than req.Since.
func (e *Engine) Sync(ctx context.Context, req Request) (Response, error) {
	now := time.Now().UnixMilli()
	var newlyAddedFeeds []string

	for _, sub := range req.Subscriptions {
		active, err := e.store.UpsertSubscriptionLWW(ctx, sub.FeedURL, sub.SubscribedAt, sub.Deleted, sub.UpdatedAt)
		if err != nil {
			continue
		}
		if active {
			existing, _ := e.store.GetPodcast(ctx, sub.FeedURL)
			if existing != nil && existing.LastSyncedAt == 0 {
				newlyAddedFeeds = append(newlyAddedFeeds, sub.FeedURL)
			}
		}
	}

	for _, st := range req.EpisodeStates {
		_, _ = e.store.UpsertEpisodeStateLWW(ctx, st)
	}

	if req.Queue != nil && req.Queue.UpdatedAt > 0 {
		_, _ = e.store.SetQueueLWW(ctx, req.Queue.Items, req.Queue.UpdatedAt)
	}

	// Trigger background RSS fetch for newly synced subscriptions so the web app sees episodes right away
	if e.refresher != nil && len(newlyAddedFeeds) > 0 {
		go func(urls []string) {
			bgCtx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
			defer cancel()
			for _, u := range urls {
				_ = e.refresher.RefreshFeed(bgCtx, u)
			}
		}(newlyAddedFeeds)
	}

	subs, err := e.store.GetSubscriptionsSince(ctx, req.Since)
	if err != nil {
		return Response{}, err
	}
	subDeltas := make([]SubscriptionDelta, 0, len(subs))
	for _, s := range subs {
		subDeltas = append(subDeltas, SubscriptionDelta{
			FeedURL:      s.FeedURL,
			SubscribedAt: s.SubscribedAt,
			Deleted:      s.UnsubscribedAt != nil,
			UpdatedAt:    s.UpdatedAt,
		})
	}

	states, err := e.store.GetEpisodeStatesSince(ctx, req.Since)
	if err != nil {
		return Response{}, err
	}
	if states == nil {
		states = []db.EpisodeState{}
	}

	queue, err := e.store.GetQueue(ctx)
	if err != nil {
		return Response{}, err
	}
	var queueOut *db.QueueState
	if queue.UpdatedAt > req.Since {
		queueOut = &queue
	}

	return Response{
		ServerTime:    now,
		Subscriptions: subDeltas,
		EpisodeStates: states,
		Queue:         queueOut,
	}, nil
}
