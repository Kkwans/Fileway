package medialibrary

import (
	"context"
	"database/sql"
	"errors"
)

// SeriesPlaybackOrder binds the explicit continue action to one observed
// local episode position, never to a guessed progress percentage.
type SeriesPlaybackOrder struct {
	SeriesID                string `json:"seriesId"`
	SeasonID                string `json:"seasonId"`
	EpisodeID               string `json:"episodeId"`
	OrderID                 string `json:"orderId"`
	OrderRevision           int64  `json:"orderRevision"`
	SeriesStructureRevision int64  `json:"seriesStructureRevision"`
	SeasonNumber            int    `json:"seasonNumber"`
	EpisodeNumber           int    `json:"episodeNumber"`
}

func (order SeriesPlaybackOrder) ValidForEpisode(itemID string) bool {
	idOK := func(id string) bool {
		if len(id) == 0 || len(id) > 128 {
			return false
		}
		for _, c := range id {
			if !(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '_' || c == '-') {
				return false
			}
		}
		return true
	}
	return order.EpisodeID == itemID && idOK(order.EpisodeID) && idOK(order.SeriesID) && idOK(order.SeasonID) && idOK(order.OrderID) &&
		order.OrderRevision > 0 && order.SeriesStructureRevision > 0 && order.SeasonNumber >= 0 && order.SeasonNumber <= 999 && order.EpisodeNumber >= 1 && order.EpisodeNumber <= 9999
}

var ErrSeriesPlaybackOrderChanged = errors.New("series playback order changed")

// Use the same SQLite transaction as the checkpoint verification and its
// writer transfer. The caller already revalidated actor and exact native file.
func verifySeriesPlaybackOrder(ctx context.Context, tx *sql.Tx, a *PlaybackAccess, o SeriesPlaybackOrder) error {
	var present int
	err := tx.QueryRowContext(ctx, `
SELECT 1
FROM episode_order eo
JOIN library l ON l.id=eo.library_id AND l.archived_at IS NULL AND l.owner_user_id=?
JOIN library_item root ON root.library_id=eo.library_id AND root.id=eo.series_id AND root.kind='series' AND root.archived_at IS NULL
JOIN item_structure sr ON sr.library_id=root.library_id AND sr.item_id=root.id AND sr.superseded_by IS NULL AND sr.structure_revision=?
JOIN season_position sp ON sp.library_id=eo.library_id AND sp.order_id=eo.id AND sp.season_number=?
JOIN library_item season ON season.library_id=sp.library_id AND season.id=sp.season_id AND season.kind='season' AND season.archived_at IS NULL AND season.parent_id=root.id
JOIN item_structure ss ON ss.library_id=season.library_id AND ss.item_id=season.id AND ss.superseded_by IS NULL AND ss.series_id=root.id AND ss.season_id=season.id
JOIN episode_position ep ON ep.library_id=sp.library_id AND ep.order_id=sp.order_id AND ep.season_number=sp.season_number AND ep.episode_number=?
JOIN library_item item ON item.library_id=ep.library_id AND item.id=ep.episode_id AND item.kind='episode' AND item.archived_at IS NULL AND item.parent_id=season.id
JOIN item_structure st ON st.library_id=item.library_id AND st.item_id=item.id AND st.superseded_by IS NULL AND st.series_id=root.id AND st.season_id=season.id
JOIN file_item_mapping fm INDEXED BY file_item_mapping_active ON fm.library_id=item.library_id AND fm.item_id=item.id AND fm.variant_id=? AND fm.source_file_id=? AND COALESCE(fm.binding_id,'')=?
 AND fm.binding_epoch=? AND fm.active=1 AND fm.role='single'
WHERE eo.library_id=? AND eo.id=? AND eo.revision=? AND eo.series_id=? AND eo.scheme='local' AND season.id=? AND item.id=?
 AND NOT EXISTS (
   SELECT 1 FROM variant alias INDEXED BY variant_file
   CROSS JOIN file_item_mapping mapped INDEXED BY file_item_mapping_active ON mapped.library_id=alias.library_id AND mapped.variant_id=alias.id AND mapped.active=1
   JOIN library_item sibling ON sibling.library_id=mapped.library_id AND sibling.id=mapped.item_id AND sibling.kind='episode'
   WHERE alias.source_file_id=fm.source_file_id AND mapped.library_id=fm.library_id AND mapped.source_file_id=fm.source_file_id
    AND COALESCE(mapped.binding_id,'')=COALESCE(fm.binding_id,'') AND mapped.binding_epoch=fm.binding_epoch AND mapped.item_id<>fm.item_id
    AND (mapped.confirmed_by='manual' OR mapped.evidence_id IS NULL OR EXISTS (
      SELECT 1 FROM identification_evidence ie WHERE ie.id=mapped.evidence_id AND ie.match_state!='needs_review'))
 )
LIMIT 1`,
		a.ViewerUserID, o.SeriesStructureRevision, o.SeasonNumber, o.EpisodeNumber, a.VariantID, a.SourceFileID, a.BindingID, a.Binding.ProofEpoch,
		a.LibraryID, o.OrderID, o.OrderRevision, o.SeriesID, o.SeasonID, a.ItemID).Scan(&present)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrSeriesPlaybackOrderChanged
	}
	return err
}
