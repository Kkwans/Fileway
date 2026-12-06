package mediascan

import (
	"context"
	"path/filepath"
	"testing"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/mediasource"
)

func TestSchedulerAutoPatrolDetectsNewVideoAndEnqueuesIncrementalScan(t *testing.T) {
	fixture := newScanFixture(t)
	fixture.write(t, "existing.mp4", "fixture video")
	database := filepath.Join(t.TempDir(), "catalog.db")
	store, err := medialibrary.Open(t.Context(), database)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = store.Close() })

	lib, err := store.CreateLibrary(t.Context(), 7, "Movies")
	if err != nil {
		t.Fatalf("create library: %v", err)
	}
	_ = createSchedulerSource(t, fixture, store, lib.ID, lib.Revision, "cfg-patrol", "/", "op-bind-patrol")
	resolve := func(ctx context.Context, _ *medialibrary.LibrarySource) (mediasource.LocalAuthority, error) {
		return fixture.resolve(ctx)
	}

	scheduler, err := NewScheduler(t.Context(), store, resolve)
	if err != nil {
		t.Fatalf("new scheduler: %v", err)
	}
	defer func() { _ = scheduler.Close() }()

	// First patrol seeds baseline fingerprint without enqueueing a scan.
	if n, err := scheduler.PatrolOnce(t.Context()); err != nil || n != 0 {
		t.Fatalf("first patrol: enqueued=%d err=%v", n, err)
	}
	// Unchanged directory does not enqueue a scan.
	if n, err := scheduler.PatrolOnce(t.Context()); err != nil || n != 0 {
		t.Fatalf("unchanged patrol: enqueued=%d err=%v", n, err)
	}
	// Adding a new video triggers an incremental scan automatically.
	fixture.write(t, "Sakuran.2006.1080p.mkv", "new movie bytes")
	if n, err := scheduler.PatrolOnce(t.Context()); err != nil || n != 1 {
		t.Fatalf("expected 1 auto-enqueued incremental scan, got n=%d err=%v", n, err)
	}
	// Next patrol without further changes enqueues 0.
	if n, err := scheduler.PatrolOnce(t.Context()); err != nil || n != 0 {
		t.Fatalf("post-change idle patrol: enqueued=%d err=%v", n, err)
	}
}
