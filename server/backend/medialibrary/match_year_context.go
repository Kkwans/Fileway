package medialibrary

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"path"
	"strconv"
	"strings"

	"github.com/Kkwans/nas-file-browser/backend/mediametadata"
)

// SeriesFilenameYearContext identifies the local season whose directory
// supplied a filename-derived series year. The caller must independently
// authorize the season and revalidate the source and item revisions.
type SeriesFilenameYearContext struct {
	SeasonID string
	Number   int
	Evidence []SeriesFilenameYearEvidence
}

type SeriesFilenameYearEvidence struct {
	ItemID, SourceFileID, BindingID string
	BindingEpoch                    int64
}

func (store *Store) GetSeriesFilenameYearContext(ctx context.Context, actor uint, libraryID, seriesID string) (*SeriesFilenameYearContext, error) {
	if _, err := activeCatalogLibrary(ctx, store.db, actor, libraryID); err != nil {
		return nil, err
	}
	var sourceKey []byte
	var binding string
	var epoch int64
	var locked bool
	var encodedYear string
	err := store.db.QueryRowContext(ctx, `SELECT source_key,COALESCE(source_binding_id,''),source_binding_epoch,locked,value_json
FROM item_field WHERE library_id=? AND item_id=? AND field='year' AND source='filename' AND explicit_clear=0`, libraryID, seriesID).
		Scan(&sourceKey, &binding, &epoch, &locked, &encodedYear)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	if locked || len(sourceKey) == 0 || binding == "" || epoch < 1 {
		return nil, nil
	}
	var years []string
	if json.Unmarshal([]byte(encodedYear), &years) != nil || len(years) != 1 {
		return nil, nil
	}
	rows, err := store.db.QueryContext(ctx, `SELECT dc.id,dc.directory_locator,dc.season_id,dc.season_number
FROM directory_context dc JOIN library_source ls ON ls.library_id=dc.library_id AND ls.binding_id=dc.binding_id
 AND ls.proof_epoch=dc.binding_epoch AND ls.active_proof_version=1
JOIN season_position sp ON sp.library_id=dc.library_id AND sp.season_id=dc.season_id AND sp.season_number=dc.season_number
JOIN episode_order eo ON eo.library_id=sp.library_id AND eo.id=sp.order_id AND eo.series_id=? AND eo.scheme='local'
WHERE dc.library_id=? AND dc.binding_id=? AND dc.binding_epoch=? AND dc.local_series_id=?
 AND dc.series_id=? AND dc.local_season_id=dc.season_id AND dc.series_problem='' AND dc.season_problem=''
LIMIT 101`, seriesID, libraryID, binding, epoch, seriesID, seriesID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var result *SeriesFilenameYearContext
	var contextID string
	count := 0
	for rows.Next() {
		count++
		if count > 100 {
			return nil, nil
		}
		var locator []byte
		var seasonID, currentContext string
		var number int
		if err := rows.Scan(&currentContext, &locator, &seasonID, &number); err != nil {
			return nil, err
		}
		if path.Base(strings.TrimRight(string(locator), "/")) != string(sourceKey) {
			continue
		}
		if result != nil { // A repeated basename cannot prove which directory supplied the year.
			return nil, nil
		}
		result = &SeriesFilenameYearContext{SeasonID: seasonID, Number: number}
		contextID = currentContext
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	if err := rows.Close(); err != nil {
		return nil, err
	}
	if result == nil {
		return nil, nil
	}
	// The scanner can create season 1 when numbering was absent. Require
	// explicit, consistent SxxExx evidence from at least two distinct files;
	// the HTTP layer authorizes those exact files before using this context.
	evidenceRows, err := store.db.QueryContext(ctx, `SELECT ie.evidence_json,m.item_id,ie.source_file_id
FROM identification_evidence ie JOIN file_item_mapping m ON m.evidence_id=ie.id AND m.active=1
JOIN item_structure st ON st.library_id=m.library_id AND st.item_id=m.item_id AND st.season_id=? AND st.superseded_by IS NULL
WHERE ie.library_id=? AND ie.binding_id=? AND ie.binding_epoch=? AND ie.context_id=? AND ie.match_state!='needs_review'
LIMIT 129`, result.SeasonID, libraryID, binding, epoch, contextID)
	if err != nil {
		return nil, err
	}
	defer evidenceRows.Close()
	seen := map[string]bool{}
	rowCount := 0
	for evidenceRows.Next() {
		rowCount++
		if rowCount > 128 {
			return nil, nil
		}
		var encoded, itemID, fileID string
		if err := evidenceRows.Scan(&encoded, &itemID, &fileID); err != nil {
			return nil, err
		}
		var name mediametadata.ParsedName
		if json.Unmarshal([]byte(encoded), &name) != nil || name.Directory == nil || name.Directory.OriginalName != string(sourceKey) {
			continue
		}
		if name.Year != nil && strconv.Itoa(*name.Year) != years[0] || name.Directory.Year != nil && strconv.Itoa(*name.Directory.Year) != years[0] {
			continue
		}
		matchesYear := name.Year != nil && strconv.Itoa(*name.Year) == years[0] || name.Directory.Year != nil && strconv.Itoa(*name.Directory.Year) == years[0]
		explicit := false
		for _, hint := range name.Evidence {
			if hint.Kind == "season_episode" {
				explicit = true
			}
		}
		if !matchesYear || !explicit || len(name.SeasonEpisodes) != 1 || name.SeasonEpisodes[0].Season != result.Number || seen[fileID] {
			continue
		}
		seen[fileID] = true
		result.Evidence = append(result.Evidence, SeriesFilenameYearEvidence{ItemID: itemID, SourceFileID: fileID, BindingID: binding, BindingEpoch: epoch})
	}
	if err := evidenceRows.Err(); err != nil {
		return nil, err
	}
	if len(result.Evidence) < 2 {
		return nil, nil
	}
	return result, nil
}
