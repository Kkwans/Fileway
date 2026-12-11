package medialibrary

import (
	"context"
	"database/sql"
	"errors"
)

// repairLegacyLocalSeasonTx handles one old consolidation shape: a scope has
// identified the same provider work twice, the old series was superseded, but
// its active episodes are still ordered below the old season. A rescan may
// repair this only when every position is still observed in the same binding.
// Keep episode, edition, variant, mapping, and watch identities intact.
func repairLegacyLocalSeasonTx(ctx context.Context, tx *sql.Tx, actor uint, binding SourceBindingRef,
	current *directoryContext, seriesID string, number int, observed map[int]struct{},
) (string, error) {
	var oldSeries, oldOrder, targetSeason, targetOrder string
	err := tx.QueryRowContext(ctx, `SELECT previous.series_id,previous.id,destination.season_id,active_order.id
FROM season_position original
JOIN episode_order previous ON previous.library_id=original.library_id AND previous.id=original.order_id AND previous.scheme='local'
JOIN library_item previous_series ON previous_series.library_id=previous.library_id AND previous_series.id=previous.series_id AND previous_series.kind='series'
JOIN item_structure previous_structure ON previous_structure.library_id=previous.library_id AND previous_structure.item_id=previous.series_id
JOIN library_item active_series ON active_series.library_id=previous.library_id AND active_series.id=previous_structure.superseded_by AND active_series.archived_at IS NULL
JOIN item_provider_match old_match ON old_match.library_id=previous.library_id AND old_match.item_id=previous.series_id AND old_match.revision=previous_series.revision
JOIN item_provider_match new_match ON new_match.library_id=previous.library_id AND new_match.item_id=active_series.id AND new_match.revision=active_series.revision
 AND new_match.provider=old_match.provider AND new_match.entity_kind=old_match.entity_kind AND new_match.external_id=old_match.external_id
JOIN episode_order active_order ON active_order.library_id=previous.library_id AND active_order.series_id=active_series.id AND active_order.scheme='local'
JOIN season_position destination ON destination.library_id=active_order.library_id AND destination.order_id=active_order.id AND destination.season_number=original.season_number
JOIN library_item old_season ON old_season.library_id=original.library_id AND old_season.id=original.season_id AND old_season.kind='season'
JOIN item_structure old_structure ON old_structure.library_id=original.library_id AND old_structure.item_id=original.season_id AND old_structure.superseded_by IS NULL
JOIN library_item new_season ON new_season.library_id=destination.library_id AND new_season.id=destination.season_id AND new_season.kind='season'
 AND new_season.parent_id=active_series.id AND new_season.archived_at IS NULL
JOIN item_structure new_structure ON new_structure.library_id=destination.library_id AND new_structure.item_id=destination.season_id AND new_structure.superseded_by IS NULL
WHERE original.library_id=? AND original.season_id=? AND original.season_number=? AND active_series.id=?
 AND old_match.provider='tmdb' AND old_match.entity_kind='series'
 AND old_season.parent_id IN (previous.series_id,active_series.id)
 AND (old_structure.series_id=previous.series_id OR old_structure.series_id=active_series.id)
 AND NOT EXISTS (SELECT 1 FROM episode_order other WHERE other.library_id=previous.library_id AND other.series_id=previous.series_id AND other.id<>previous.id)
 AND NOT EXISTS (SELECT 1 FROM episode_position e WHERE e.library_id=destination.library_id AND e.order_id=destination.order_id AND e.season_number=destination.season_number)
 AND NOT EXISTS (SELECT 1 FROM library_item e WHERE e.library_id=destination.library_id AND e.parent_id=destination.season_id)
 AND NOT EXISTS (SELECT 1 FROM directory_context d WHERE d.library_id=original.library_id AND d.local_season_id=original.season_id AND d.id<>?)
 AND NOT EXISTS (SELECT 1 FROM item_field f WHERE f.library_id=original.library_id AND f.item_id=original.season_id AND (f.locked=1 OR f.source='manual'))
 AND NOT EXISTS (SELECT 1 FROM user_item_state u WHERE u.library_id=original.library_id AND (u.item_id=original.season_id OR
  (u.item_id IN (previous.series_id,active_series.id) AND u.watch_reset_revision<>0)))`,
		binding.LibraryID, current.LocalSeasonID, number, seriesID, current.ID).Scan(&oldSeries, &oldOrder, &targetSeason, &targetOrder)
	if errors.Is(err, sql.ErrNoRows) {
		return "", nil
	}
	if err != nil {
		return "", err
	}
	rows, err := tx.QueryContext(ctx, `SELECT p.episode_id,p.episode_number,
 e.kind='episode' AND e.parent_id=? AND e.archived_at IS NULL AND st.superseded_by IS NULL
 AND st.season_id=? AND st.series_id IN (?,?)
 AND EXISTS (SELECT 1 FROM file_item_mapping m WHERE m.library_id=p.library_id AND m.item_id=p.episode_id AND m.active=1)
 AND NOT EXISTS (SELECT 1 FROM file_item_mapping m WHERE m.library_id=p.library_id AND m.item_id=p.episode_id AND m.active=1
  AND (m.binding_id IS NOT ? OR m.binding_epoch<>? OR m.confirmed_by='manual'))
 AND NOT EXISTS (SELECT 1 FROM episode_position q WHERE q.library_id=p.library_id AND q.order_id=? AND q.episode_id=p.episode_id)
FROM episode_position p JOIN library_item e ON e.library_id=p.library_id AND e.id=p.episode_id
JOIN item_structure st ON st.library_id=p.library_id AND st.item_id=p.episode_id
WHERE p.library_id=? AND p.order_id=? AND p.season_number=?`, current.LocalSeasonID, current.LocalSeasonID,
		oldSeries, seriesID, binding.BindingID, binding.ProofEpoch, targetOrder, binding.LibraryID, oldOrder, number)
	if err != nil {
		return "", err
	}
	type episodePosition struct {
		id     string
		number int
	}
	var episodes []episodePosition
	for rows.Next() {
		var ep episodePosition
		var eligible sql.NullBool
		if err = rows.Scan(&ep.id, &ep.number, &eligible); err != nil {
			_ = rows.Close()
			return "", err
		}
		if _, ok := observed[ep.number]; !ok || !eligible.Bool {
			return "", rows.Close()
		}
		episodes = append(episodes, ep)
	}
	if err := errors.Join(rows.Err(), rows.Close()); err != nil {
		return "", err
	}
	var children int
	if err := tx.QueryRowContext(ctx, `SELECT count(*) FROM library_item WHERE library_id=? AND parent_id=? AND archived_at IS NULL`,
		binding.LibraryID, current.LocalSeasonID).Scan(&children); err != nil {
		return "", err
	}
	if len(episodes) == 0 || len(episodes) != children {
		return "", nil
	}
	for _, ep := range episodes {
		if _, err := tx.ExecContext(ctx, `INSERT INTO episode_position(library_id,order_id,season_number,episode_number,episode_id) VALUES(?,?,?,?,?)`,
			binding.LibraryID, targetOrder, number, ep.number, ep.id); err != nil {
			return "", err
		}
		if _, err := tx.ExecContext(ctx, `UPDATE library_item SET parent_id=? WHERE library_id=? AND id=?`, targetSeason, binding.LibraryID, ep.id); err != nil {
			return "", err
		}
		if _, err := tx.ExecContext(ctx, `UPDATE item_structure SET series_id=?,season_id=?,structure_revision=structure_revision+1 WHERE library_id=? AND item_id=?`,
			seriesID, targetSeason, binding.LibraryID, ep.id); err != nil {
			return "", err
		}
	}
	if _, err := tx.ExecContext(ctx, `UPDATE item_structure SET superseded_by=?,structure_revision=structure_revision+1 WHERE library_id=? AND item_id=?`,
		targetSeason, binding.LibraryID, current.LocalSeasonID); err != nil {
		return "", err
	}
	var revision int64
	if err := tx.QueryRowContext(ctx, `UPDATE episode_order SET revision=revision+1 WHERE library_id=? AND id=? RETURNING revision`, binding.LibraryID, targetOrder).Scan(&revision); err != nil {
		return "", err
	}
	return targetSeason, publishCatalogChange(ctx, tx, actor, binding.LibraryID, "catalog.series.season.repaired", catalogChange{ItemID: seriesID, Revision: revision})
}
