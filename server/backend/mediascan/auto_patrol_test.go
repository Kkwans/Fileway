package mediascan

import (
	"context"
	"crypto/sha256"
	"path/filepath"
	"testing"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/mediasource"
)

func TestPatrolFingerprintIncludesDescendantsBeyondOneBatch(t *testing.T) {
	fixture := newScanFixture(t)
	fixture.write(t, "a/season/file.mp4", "fixture")
	fixture.write(t, "z/season/file.mp4", "fixture")
	source, err := mediasource.NewLocal("/media", fixture.resolve)
	if err != nil {
		t.Fatal(err)
	}
	fingerprint := func(expectContinuation bool) [sha256.Size]byte {
		t.Helper()
		walk := patrolWalk{pending: []patrolDirectory{{}}, digest: sha256.New()}
		if err := walk.advance(t.Context(), source, 2); err != nil {
			t.Fatal(err)
		}
		if expectContinuation && len(walk.pending) == 0 {
			t.Fatal("expected a cursor after two directories")
		}
		for len(walk.pending) != 0 {
			if err := walk.advance(t.Context(), source, 2); err != nil {
				t.Fatal(err)
			}
		}
		return [sha256.Size]byte(walk.digest.Sum(nil))
	}
	before := fingerprint(true)
	if again := fingerprint(false); again != before {
		t.Fatal("unchanged tree produced a different fingerprint")
	}
	fixture.write(t, "z/season/file.mp4", "larger replacement bytes")
	if after := fingerprint(false); after == before {
		t.Fatal("patrol missed a change beyond its first directory batch")
	}
}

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

	// With no durable checkpoint, rescan once instead of treating downtime
	// changes as already observed.
	if n, err := scheduler.PatrolOnce(t.Context()); err != nil || n != 1 {
		t.Fatalf("first patrol: enqueued=%d err=%v", n, err)
	}
	// Unchanged directory does not enqueue a scan.
	if n, err := scheduler.PatrolOnce(t.Context()); err != nil || n != 0 {
		t.Fatalf("unchanged patrol: enqueued=%d err=%v", n, err)
	}
	page, err := store.ListLibraryScans(t.Context(), 7, lib.ID, "", 10)
	if err != nil || len(page.Items) != 1 {
		t.Fatalf("expected a single initial job: %+v %v", page, err)
	}
	if job := waitSchedulerJob(t, store, 7, page.Items[0].ID, "completed"); job.Checkpoint.Mode != medialibrary.ScanModeIncremental {
		t.Fatalf("unexpected scan mode: %s", job.Checkpoint.Mode)
	}
	if err := scheduler.Close(); err != nil {
		t.Fatal(err)
	}
	// Adding a video while stopped must still trigger the next patrol.
	fixture.write(t, "Sakuran.2006.1080p.mkv", "new movie bytes")
	scheduler, err = NewScheduler(t.Context(), store, resolve)
	if err != nil {
		t.Fatal(err)
	}
	defer scheduler.Close()
	if n, err := scheduler.PatrolOnce(t.Context()); err != nil || n != 1 {
		t.Fatalf("expected 1 auto-enqueued incremental scan, got n=%d err=%v", n, err)
	}
	// Next patrol without further changes enqueues 0.
	if n, err := scheduler.PatrolOnce(t.Context()); err != nil || n != 0 {
		t.Fatalf("post-change idle patrol: enqueued=%d err=%v", n, err)
	}
}
