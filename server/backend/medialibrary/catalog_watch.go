package medialibrary

import (
	"context"
	"database/sql"
	"fmt"
)

const itemWatchCandidatesQuery = `SELECT w.library_id,w.item_id,w.edition_id,w.variant_id,w.source_file_id,
w.native_stamp,w.session_id,w.file_revision,w.identity_epoch,w.edition_revision,w.mapping_revision,w.reset_revision,w.series_watch_reset_revision,
w.sequence,w.position_ms,w.duration_ms,w.completed,w.updated_at,w.continue_hidden
FROM user_watch_progress w JOIN library l ON l.id=w.library_id
JOIN library_item li ON li.library_id=w.library_id AND li.id=w.item_id AND li.archived_at IS NULL
JOIN item_structure st ON st.library_id=li.library_id AND st.item_id=li.id AND st.superseded_by IS NULL
JOIN edition e ON e.library_id=w.library_id AND e.id=w.edition_id AND e.item_id=w.item_id AND e.mapping_revision=w.edition_revision
JOIN variant v ON v.library_id=w.library_id AND v.id=w.variant_id AND v.edition_id=w.edition_id AND v.source_file_id=w.source_file_id AND v.mapping_revision=w.mapping_revision
JOIN source_file f ON f.id=w.source_file_id AND f.revision=w.file_revision AND f.identity_epoch=w.identity_epoch AND f.identity_kind='native'
LEFT JOIN library_member m ON m.library_id=l.id AND m.user_id=w.user_id AND m.revoked_at IS NULL
LEFT JOIN user_item_state s ON s.user_id=w.user_id AND s.library_id=w.library_id AND s.item_id=w.item_id
LEFT JOIN user_item_state parent ON parent.user_id=w.user_id AND parent.library_id=w.library_id AND parent.item_id=st.series_id AND li.kind='episode'
WHERE w.user_id=? AND w.library_id=? AND w.item_id=? AND l.archived_at IS NULL AND ` + libraryVisibility + `
AND w.reset_revision=COALESCE(s.watch_reset_revision,0) AND w.series_watch_reset_revision=COALESCE(parent.watch_reset_revision,0) AND (w.completed=1 OR w.position_ms>0)`

// ListItemWatchCandidates returns private checkpoint evidence for one viewer
// and one item. It does not authorize a file or prove the native timeline;
// the caller must safely open it and call Matches before using the result.
func (store *Store) ListItemWatchCandidates(ctx context.Context, viewer uint, libraryID, itemID, afterEdition, afterVariant string, limit int) ([]ContinueCandidate, bool, error) {
	if viewer == 0 || libraryID == "" || itemID == "" || limit < 1 || limit > 100 ||
		(afterEdition == "") != (afterVariant == "") {
		return nil, false, fmt.Errorf("%w: item watch candidates", ErrInvalid)
	}
	rows, err := store.db.QueryContext(ctx, itemWatchCandidatesQuery+`
AND (w.edition_id>? OR (w.edition_id=? AND w.variant_id>?))
ORDER BY w.edition_id,w.variant_id LIMIT ?`, viewer, libraryID, itemID, viewer, afterEdition, afterEdition, afterVariant, limit+1)
	if err != nil {
		return nil, false, err
	}
	return scanItemWatchCandidates(rows, limit)
}

// ListRecentItemWatchCandidates provides a bounded newest-first view of one
// viewer's checkpoints for one item, without merging different timelines.
// Returned candidates still require live binding and native timeline proofs.
func (store *Store) ListRecentItemWatchCandidates(ctx context.Context, viewer uint, libraryID, itemID string, limit int) ([]ContinueCandidate, error) {
	if viewer == 0 || libraryID == "" || itemID == "" || limit < 1 || limit > 100 {
		return nil, fmt.Errorf("%w: recent item watch candidates", ErrInvalid)
	}
	rows, err := store.db.QueryContext(ctx, itemWatchCandidatesQuery+`
AND w.updated_at>0 ORDER BY w.updated_at DESC,w.edition_id DESC,w.variant_id DESC LIMIT ?`, viewer, libraryID, itemID, viewer, limit)
	if err != nil {
		return nil, err
	}
	items, _, err := scanItemWatchCandidates(rows, limit)
	return items, err
}

func scanItemWatchCandidates(rows *sql.Rows, limit int) ([]ContinueCandidate, bool, error) {
	defer func() { _ = rows.Close() }()
	items := make([]ContinueCandidate, 0, limit)
	for rows.Next() {
		var c ContinueCandidate
		err := rows.Scan(&c.LibraryID, &c.ItemID, &c.EditionID, &c.VariantID, &c.source,
			&c.stamp, &c.session, &c.fileRevision, &c.identityEpoch, &c.editionRevision, &c.mappingRevision, &c.resetRevision, &c.seriesResetRevision,
			&c.Sequence, &c.PositionMs, &c.DurationMs, &c.Completed, &c.updatedAt, &c.hidden)
		if err != nil {
			return nil, false, err
		}
		if len(items) == limit {
			return items, true, nil
		}
		c.variant = c.VariantID
		items = append(items, c)
	}
	return items, false, rows.Err()
}
