package medialibrary

import (
	"database/sql"
	"os"
	"path/filepath"
	"testing"
	"time"
)

func TestCatalogReadRevisionTracksOtherConnectionAndCloses(t *testing.T) {
	store, err := Open(t.Context(), filepath.Join(t.TempDir(), "catalog.db"))
	if err != nil {
		t.Fatal(err)
	}
	initial, err := store.CatalogReadRevision(t.Context())
	if err != nil {
		t.Fatal(err)
	}
	if _, err := store.CreateLibrary(t.Context(), 7, "isolated"); err != nil {
		t.Fatal(err)
	}
	changed, err := store.CatalogReadRevision(t.Context())
	if err != nil || changed == initial {
		t.Fatalf("commit did not advance read revision: %d -> %d: %v", initial, changed, err)
	}
	again, err := store.CatalogReadRevision(t.Context())
	if err != nil || again != changed {
		t.Fatalf("unchanged revision moved: %d -> %d: %v", changed, again, err)
	}
	closed := make(chan error, 1)
	go func() { closed <- store.Close() }()
	select {
	case err := <-closed:
		if err != nil {
			t.Fatal(err)
		}
	case <-time.After(5 * time.Second):
		t.Fatal("close blocked on the dedicated revision connection")
	}
	if _, err := store.CatalogReadRevision(t.Context()); err == nil {
		t.Fatal("closed store returned a revision")
	}
}

func TestSeriesResetMigrationAndIsolatedRestorePreserveState(t *testing.T) {
	path := filepath.Join(t.TempDir(), "catalog.db")
	store, err := Open(t.Context(), path)
	if err != nil {
		t.Fatal(err)
	}
	library := createLibrary(t, store, 7, "migration fixture")
	item := catalogItem(t, store, 7, library.ID, "fixture")
	favorite, watched := true, true
	if _, err = store.SetUserState(t.Context(), 7, library.ID, item.ID, 0, "before-upgrade", UserStatePatch{Favorite: &favorite, ManualWatched: &watched}); err != nil {
		t.Fatal(err)
	}
	if err = store.WithTx(t.Context(), func(tx *sql.Tx) error {
		_, err := tx.Exec(`ALTER TABLE user_item_state DROP COLUMN series_watch_reset_revision;
ALTER TABLE user_watch_progress DROP COLUMN series_watch_reset_revision;
PRAGMA user_version=26`)
		return err
	}); err != nil {
		t.Fatal(err)
	}
	if err = store.Close(); err != nil {
		t.Fatal(err)
	}
	if _, err = os.Stat(path + "-wal"); !os.IsNotExist(err) {
		t.Fatalf("fixture was not cleanly closed before backup: %v", err)
	}
	backup, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	backupPath := filepath.Join(t.TempDir(), "catalog-backup.db")
	if err = os.WriteFile(backupPath, backup, 0600); err != nil {
		t.Fatal(err)
	}
	check := func(name string) {
		t.Helper()
		migrated, err := Open(t.Context(), name)
		if err != nil {
			t.Fatal(err)
		}
		state, err := migrated.GetUserState(t.Context(), 7, library.ID, item.ID)
		if err != nil || !state.Favorite || state.ManualWatched == nil || !*state.ManualWatched || state.Revision != 1 || state.SeriesWatchResetRevision != 0 {
			t.Fatalf("migration/restore state: %+v %v", state, err)
		}
		var version int
		if err := migrated.db.QueryRow(`PRAGMA user_version`).Scan(&version); err != nil || version != SchemaVersion {
			t.Fatalf("schema: %d %v", version, err)
		}
		if err := migrated.Close(); err != nil {
			t.Fatal(err)
		}
	}
	check(path)
	check(backupPath)
}
