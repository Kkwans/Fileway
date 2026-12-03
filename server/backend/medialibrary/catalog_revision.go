package medialibrary

import (
	"context"
	"errors"
)

// CatalogReadRevision is an in-process change fence, not a persisted ID. A
// dedicated connection only reads PRAGMA data_version, so every commit made
// by the rest of the pool or by another process advances its observed value.
// Snapshots must not survive a Store close or server restart.
func (store *Store) CatalogReadRevision(ctx context.Context) (int64, error) {
	store.mu.Lock()
	if store.closed {
		store.mu.Unlock()
		return 0, errors.New("media catalog is closed")
	}
	store.catalogRevisionMu.Lock()
	store.mu.Unlock()
	defer store.catalogRevisionMu.Unlock()
	if store.catalogRevisionConn == nil {
		conn, err := store.db.Conn(ctx)
		if err != nil {
			return 0, err
		}
		store.catalogRevisionConn = conn
	}
	var version int64
	if err := store.catalogRevisionConn.QueryRowContext(ctx, "PRAGMA data_version").Scan(&version); err != nil {
		// A lost connection cannot be substituted without invalidating all
		// snapshots which were bound to its previous counter.
		return 0, err
	}
	return version, nil
}
