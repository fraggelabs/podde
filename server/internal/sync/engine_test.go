package sync

import (
	"context"
	"testing"

	"github.com/fraggelabs/podde/server/internal/db"
)

func TestSyncEngine_LWWConflictResolutionTombstonesAndQueue(t *testing.T) {
	store, err := db.Open(":memory:")
	if err != nil {
		t.Fatalf("open memory db: %v", err)
	}
	defer store.Close()

	ctx := context.Background()
	engine := NewEngine(store, nil)

	// Device A subscribes and listens to minute 10 (updatedAt = 2000)
	_, err = engine.Sync(ctx, Request{
		Since: 0,
		Subscriptions: []SubscriptionDelta{
			{FeedURL: "https://show.example/rss", SubscribedAt: 1000, Deleted: false, UpdatedAt: 1000},
		},
		EpisodeStates: []db.EpisodeState{
			{
				FeedURL:            "https://show.example/rss",
				GUID:               "ep-1",
				PlaybackPositionMs: 600_000,
				UpdatedAt:          2000,
			},
		},
		Queue: &db.QueueState{
			UpdatedAt: 2000,
			Items:     []db.QueueEntry{{FeedURL: "https://show.example/rss", GUID: "ep-1"}},
		},
	})
	if err != nil {
		t.Fatalf("device A sync failed: %v", err)
	}

	// Device B sends an OLDER playback position (updatedAt = 1500) -> must be IGNORED!
	respB, err := engine.Sync(ctx, Request{
		Since: 0,
		EpisodeStates: []db.EpisodeState{
			{
				FeedURL:            "https://show.example/rss",
				GUID:               "ep-1",
				PlaybackPositionMs: 120_000,
				UpdatedAt:          1500,
			},
		},
		Queue: &db.QueueState{
			UpdatedAt: 1500,
			Items:     []db.QueueEntry{},
		},
	})
	if err != nil {
		t.Fatalf("device B sync failed: %v", err)
	}
	if len(respB.EpisodeStates) != 1 || respB.EpisodeStates[0].PlaybackPositionMs != 600_000 {
		t.Fatalf("expected newer Device A progress (600000) to win, got %+v", respB.EpisodeStates)
	}
	if respB.Queue == nil || len(respB.Queue.Items) != 1 {
		t.Fatalf("expected newer queue to remain intact, got %+v", respB.Queue)
	}

	// Device A unsubscribes (tombstone at updatedAt = 3000)
	respUnsub, err := engine.Sync(ctx, Request{
		Since: 2500,
		Subscriptions: []SubscriptionDelta{
			{FeedURL: "https://show.example/rss", Deleted: true, UpdatedAt: 3000},
		},
	})
	if err != nil {
		t.Fatalf("unsubscribe sync failed: %v", err)
	}
	if len(respUnsub.Subscriptions) != 1 || !respUnsub.Subscriptions[0].Deleted {
		t.Fatalf("expected deleted tombstone delta, got %+v", respUnsub.Subscriptions)
	}

	// Stale subscribe from Device B (updatedAt = 1000) must NOT resurrect unsubscribed show
	_, err = engine.Sync(ctx, Request{
		Since: 0,
		Subscriptions: []SubscriptionDelta{
			{FeedURL: "https://show.example/rss", SubscribedAt: 1000, Deleted: false, UpdatedAt: 1000},
		},
	})
	if err != nil {
		t.Fatalf("stale subscribe sync failed: %v", err)
	}
	active, err := store.ListActivePodcasts(ctx)
	if err != nil {
		t.Fatalf("ListActivePodcasts failed: %v", err)
	}
	if len(active) != 0 {
		t.Fatalf("unsubscribed podcast was resurrected: %+v", active)
	}
}
