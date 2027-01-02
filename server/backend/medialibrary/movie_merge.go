package medialibrary

import (
	"context"
	"database/sql"
	"errors"
	"path"
	"regexp"
	"sort"
	"strings"
)

var (
	reRes4K    = regexp.MustCompile(`(?i)(^|[^a-z0-9])(2160p|4k|uhd)([^a-z0-9]|$)`)
	reRes1080P = regexp.MustCompile(`(?i)(^|[^a-z0-9])(1080p|1080i|fhd)([^a-z0-9]|$)`)
	reRes720P  = regexp.MustCompile(`(?i)(^|[^a-z0-9])(720p|hd)([^a-z0-9]|$)`)
	reRes480P  = regexp.MustCompile(`(?i)(^|[^a-z0-9])(480p|sd)([^a-z0-9]|$)`)
)

// VariantSourceLabel derives a concise user-facing source label and whether the
// locator points to local storage rather than a mounted cloud drive path.
func VariantSourceLabel(locator []byte) (string, bool) {
	lower := strings.ToLower(string(locator))
	switch {
	case strings.Contains(lower, "/115/") || strings.Contains(lower, "/115网盘/") || strings.Contains(lower, "/115cloud/"):
		return "115 网盘", false
	case strings.Contains(lower, "/cloud/") || strings.Contains(lower, "/alist/") || strings.Contains(lower, "/rclone/") ||
		strings.Contains(lower, "/webdav/") || strings.Contains(lower, "/quark/") || strings.Contains(lower, "/pikpak/") ||
		strings.Contains(lower, "/onedrive/") || strings.Contains(lower, "/aliyundrive/") || strings.Contains(lower, "/baidunetdisk/"):
		return "网盘来源", false
	default:
		return "本地来源", true
	}
}

// VariantResolution extracts a display resolution label and numeric rank from
// a media locator basename. Returns (nil, 0) when no standard tag is present.
func VariantResolution(locator []byte) (*string, int) {
	name := path.Base(string(locator))
	switch {
	case reRes4K.MatchString(name):
		label := "4K"
		return &label, 2160
	case reRes1080P.MatchString(name):
		label := "1080P"
		return &label, 1080
	case reRes720P.MatchString(name):
		label := "720P"
		return &label, 720
	case reRes480P.MatchString(name):
		label := "480P"
		return &label, 480
	default:
		return nil, 0
	}
}

type duplicateMovieCandidate struct {
	id         string
	revision   int64
	createdAt  int64
	hasUser    bool
	hasManual  bool
	isLocal    bool
	resRank    int
	maxSize    int64
	itemKind   string
}

type editionQuality struct {
	id      string
	isLocal bool
	resRank int
	size    int64
}

func bestEditionQualityTx(ctx context.Context, tx *sql.Tx, libraryID, itemID string) (isLocal bool, resRank int, maxSize int64, err error) {
	rows, err := tx.QueryContext(ctx, `SELECT lf.locator,COALESCE(sf.size_bytes,0)
FROM edition e
JOIN variant v ON v.library_id=e.library_id AND v.edition_id=e.id
JOIN source_file sf ON sf.id=v.source_file_id
LEFT JOIN library_file lf ON lf.library_id=v.library_id AND lf.source_file_id=sf.id
WHERE e.library_id=? AND e.item_id=?`, libraryID, itemID)
	if err != nil {
		return false, 0, 0, err
	}
	defer func() { _ = rows.Close() }()
	for rows.Next() {
		var loc []byte
		var size int64
		if err := rows.Scan(&loc, &size); err != nil {
			return false, 0, 0, err
		}
		_, local := VariantSourceLabel(loc)
		_, rank := VariantResolution(loc)
		if local && !isLocal {
			isLocal = true
			resRank = rank
			maxSize = size
		} else if local == isLocal {
			if rank > resRank || (rank == resRank && size > maxSize) {
				resRank = rank
				maxSize = size
			}
		}
	}
	return isLocal, resRank, maxSize, rows.Err()
}

func mergeUserItemStateTx(ctx context.Context, tx *sql.Tx, libraryID, primaryID, secondaryID string) error {
	rows, err := tx.QueryContext(ctx, `SELECT user_id,favorite,manual_watched,watch_reset_revision,revision,updated_at,series_watch_reset_revision
FROM user_item_state WHERE library_id=? AND item_id=?`, libraryID, secondaryID)
	if err != nil {
		return err
	}
	type rowState struct {
		userID      int64
		favorite    int64
		watched     sql.NullInt64
		watchReset  int64
		revision    int64
		updatedAt   int64
		seriesReset int64
	}
	var secondaries []rowState
	for rows.Next() {
		var s rowState
		if err := rows.Scan(&s.userID, &s.favorite, &s.watched, &s.watchReset, &s.revision, &s.updatedAt, &s.seriesReset); err != nil {
			_ = rows.Close()
			return err
		}
		secondaries = append(secondaries, s)
	}
	if err := errors.Join(rows.Err(), rows.Close()); err != nil {
		return err
	}
	for _, s := range secondaries {
		var pFav, pReset, pRev, pUpdated, pSeriesReset int64
		var pWatched sql.NullInt64
		err := tx.QueryRowContext(ctx, `SELECT favorite,manual_watched,watch_reset_revision,revision,updated_at,series_watch_reset_revision
FROM user_item_state WHERE user_id=? AND library_id=? AND item_id=?`, s.userID, libraryID, primaryID).
			Scan(&pFav, &pWatched, &pReset, &pRev, &pUpdated, &pSeriesReset)
		if errors.Is(err, sql.ErrNoRows) {
			if _, err := tx.ExecContext(ctx, `INSERT INTO user_item_state(user_id,library_id,item_id,favorite,manual_watched,watch_reset_revision,revision,updated_at,series_watch_reset_revision)
VALUES(?,?,?,?,?,?,?,?,?)`, s.userID, libraryID, primaryID, s.favorite, s.watched, s.watchReset, s.revision, s.updatedAt, s.seriesReset); err != nil {
				return err
			}
			continue
		}
		if err != nil {
			return err
		}
		newFav := pFav
		if s.favorite > newFav {
			newFav = s.favorite
		}
		newWatched := pWatched
		newReset := pReset
		newSeriesReset := pSeriesReset
		newUpdated := pUpdated
		if (!pWatched.Valid && s.watched.Valid) || (s.watched.Valid && s.updatedAt > pUpdated) {
			newWatched = s.watched
			if s.watchReset > newReset {
				newReset = s.watchReset
			}
			if s.seriesReset > newSeriesReset {
				newSeriesReset = s.seriesReset
			}
		}
		if s.updatedAt > newUpdated {
			newUpdated = s.updatedAt
		}
		if newFav != pFav || newWatched != pWatched || newReset != pReset || newSeriesReset != pSeriesReset || newUpdated != pUpdated {
			if _, err := tx.ExecContext(ctx, `UPDATE user_item_state SET favorite=?,manual_watched=?,watch_reset_revision=?,revision=revision+1,updated_at=?,series_watch_reset_revision=?
WHERE user_id=? AND library_id=? AND item_id=?`, newFav, newWatched, newReset, newUpdated, newSeriesReset, s.userID, libraryID, primaryID); err != nil {
				return err
			}
		}
	}
	return nil
}

func mergeUserWatchProgressTx(ctx context.Context, tx *sql.Tx, libraryID, primaryID, secondaryID, editionID string) error {
	rows, err := tx.QueryContext(ctx, `SELECT user_id,variant_id,updated_at FROM user_watch_progress WHERE library_id=? AND item_id=? AND edition_id=?`,
		libraryID, secondaryID, editionID)
	if err != nil {
		return err
	}
	type progressKey struct {
		userID    int64
		variantID string
		updatedAt int64
	}
	var entries []progressKey
	for rows.Next() {
		var k progressKey
		if err := rows.Scan(&k.userID, &k.variantID, &k.updatedAt); err != nil {
			_ = rows.Close()
			return err
		}
		entries = append(entries, k)
	}
	if err := errors.Join(rows.Err(), rows.Close()); err != nil {
		return err
	}
	for _, k := range entries {
		var existingUpdated int64
		err := tx.QueryRowContext(ctx, `SELECT updated_at FROM user_watch_progress WHERE user_id=? AND library_id=? AND item_id=? AND edition_id=? AND variant_id=?`,
			k.userID, libraryID, primaryID, editionID, k.variantID).Scan(&existingUpdated)
		if errors.Is(err, sql.ErrNoRows) {
			if _, err := tx.ExecContext(ctx, `UPDATE user_watch_progress SET item_id=? WHERE user_id=? AND library_id=? AND item_id=? AND edition_id=? AND variant_id=?`,
				primaryID, k.userID, libraryID, secondaryID, editionID, k.variantID); err != nil {
				return err
			}
			continue
		}
		if err != nil {
			return err
		}
		if k.updatedAt > existingUpdated {
			if _, err := tx.ExecContext(ctx, `DELETE FROM user_watch_progress WHERE user_id=? AND library_id=? AND item_id=? AND edition_id=? AND variant_id=?`,
				k.userID, libraryID, primaryID, editionID, k.variantID); err != nil {
				return err
			}
			if _, err := tx.ExecContext(ctx, `UPDATE user_watch_progress SET item_id=? WHERE user_id=? AND library_id=? AND item_id=? AND edition_id=? AND variant_id=?`,
				primaryID, k.userID, libraryID, secondaryID, editionID, k.variantID); err != nil {
				return err
			}
		} else {
			if _, err := tx.ExecContext(ctx, `DELETE FROM user_watch_progress WHERE user_id=? AND library_id=? AND item_id=? AND edition_id=? AND variant_id=?`,
				k.userID, libraryID, secondaryID, editionID, k.variantID); err != nil {
				return err
			}
		}
	}
	return nil
}

func recomputeDefaultEditionTx(ctx context.Context, tx *sql.Tx, libraryID, itemID string) error {
	rows, err := tx.QueryContext(ctx, `SELECT e.id,lf.locator,COALESCE(sf.size_bytes,0)
FROM edition e
LEFT JOIN variant v ON v.library_id=e.library_id AND v.edition_id=e.id
LEFT JOIN source_file sf ON sf.id=v.source_file_id
LEFT JOIN library_file lf ON lf.library_id=v.library_id AND lf.source_file_id=sf.id
WHERE e.library_id=? AND e.item_id=?
ORDER BY e.id`, libraryID, itemID)
	if err != nil {
		return err
	}
	byID := make(map[string]*editionQuality)
	for rows.Next() {
		var edID string
		var loc []byte
		var size int64
		if err := rows.Scan(&edID, &loc, &size); err != nil {
			_ = rows.Close()
			return err
		}
		_, local := VariantSourceLabel(loc)
		_, rank := VariantResolution(loc)
		q, ok := byID[edID]
		if !ok {
			byID[edID] = &editionQuality{id: edID, isLocal: local, resRank: rank, size: size}
		} else if (local && !q.isLocal) || (local == q.isLocal && (rank > q.resRank || (rank == q.resRank && size > q.size))) {
			q.isLocal = local
			q.resRank = rank
			q.size = size
		}
	}
	if err := errors.Join(rows.Err(), rows.Close()); err != nil {
		return err
	}
	if len(byID) == 0 {
		return nil
	}
	list := make([]editionQuality, 0, len(byID))
	for _, q := range byID {
		list = append(list, *q)
	}
	sort.Slice(list, func(i, j int) bool {
		if list[i].isLocal != list[j].isLocal {
			return list[i].isLocal
		}
		if list[i].resRank != list[j].resRank {
			return list[i].resRank > list[j].resRank
		}
		if list[i].size != list[j].size {
			return list[i].size > list[j].size
		}
		return list[i].id < list[j].id
	})
	bestID := list[0].id
	if _, err := tx.ExecContext(ctx, `UPDATE edition SET is_default=0 WHERE library_id=? AND item_id=? AND is_default=1`,
		libraryID, itemID); err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx, `UPDATE edition SET is_default=1 WHERE library_id=? AND item_id=? AND id=?`,
		libraryID, itemID, bestID); err != nil {
		return err
	}
	return nil
}

// mergeDuplicateMoviesForExternalIDTx consolidates multiple active movie/video
// items in the same library that match the same TMDB movie external_id into a
// single canonical library_item carrying every distinct edition/variant source.
func mergeDuplicateMoviesForExternalIDTx(ctx context.Context, tx *sql.Tx, actor uint, libraryID string, externalID int64) (string, int, error) {
	rows, err := tx.QueryContext(ctx, `SELECT i.id,i.revision,i.created_at,i.kind,
EXISTS(SELECT 1 FROM user_item_state u WHERE u.library_id=i.library_id AND u.item_id=i.id AND (u.favorite=1 OR u.manual_watched IS NOT NULL))
 OR EXISTS(SELECT 1 FROM user_watch_progress w WHERE w.library_id=i.library_id AND w.item_id=i.id),
EXISTS(SELECT 1 FROM item_field f WHERE f.library_id=i.library_id AND f.item_id=i.id AND (f.locked=1 OR f.source='manual'))
FROM item_provider_match pm
JOIN library_item i ON i.library_id=pm.library_id AND i.id=pm.item_id
JOIN item_structure st ON st.library_id=i.library_id AND st.item_id=i.id
WHERE pm.library_id=? AND pm.provider='tmdb' AND pm.entity_kind='movie' AND pm.external_id=?
 AND i.archived_at IS NULL AND st.superseded_by IS NULL AND i.kind IN ('movie','video')`, libraryID, externalID)
	if err != nil {
		return "", 0, err
	}
	var candidates []duplicateMovieCandidate
	for rows.Next() {
		var c duplicateMovieCandidate
		if err := rows.Scan(&c.id, &c.revision, &c.createdAt, &c.itemKind, &c.hasUser, &c.hasManual); err != nil {
			_ = rows.Close()
			return "", 0, err
		}
		candidates = append(candidates, c)
	}
	if err := errors.Join(rows.Err(), rows.Close()); err != nil {
		return "", 0, err
	}
	if len(candidates) < 2 {
		if len(candidates) == 1 {
			return candidates[0].id, 0, nil
		}
		return "", 0, nil
	}
	for i := range candidates {
		local, rank, size, err := bestEditionQualityTx(ctx, tx, libraryID, candidates[i].id)
		if err != nil {
			return "", 0, err
		}
		candidates[i].isLocal = local
		candidates[i].resRank = rank
		candidates[i].maxSize = size
	}
	sort.Slice(candidates, func(i, j int) bool {
		a, b := candidates[i], candidates[j]
		if a.hasUser != b.hasUser {
			return a.hasUser
		}
		if a.hasManual != b.hasManual {
			return a.hasManual
		}
		if a.isLocal != b.isLocal {
			return a.isLocal
		}
		if a.resRank != b.resRank {
			return a.resRank > b.resRank
		}
		if a.maxSize != b.maxSize {
			return a.maxSize > b.maxSize
		}
		if a.createdAt != b.createdAt {
			return a.createdAt < b.createdAt
		}
		return a.id < b.id
	})
	primary := candidates[0]
	// Collect active source_file_ids already owned by primary to skip duplicate
	// file pointers when merging editions.
	primaryFiles := make(map[string]struct{})
	pfRows, err := tx.QueryContext(ctx, `SELECT v.source_file_id
FROM edition e JOIN variant v ON v.library_id=e.library_id AND v.edition_id=e.id
WHERE e.library_id=? AND e.item_id=?`, libraryID, primary.id)
	if err != nil {
		return "", 0, err
	}
	for pfRows.Next() {
		var sfid string
		if err := pfRows.Scan(&sfid); err != nil {
			_ = pfRows.Close()
			return "", 0, err
		}
		primaryFiles[sfid] = struct{}{}
	}
	if err := errors.Join(pfRows.Err(), pfRows.Close()); err != nil {
		return "", 0, err
	}

	mergedCount := 0
	for _, sec := range candidates[1:] {
		type secEdition struct {
			id      string
			fileIDs []string
		}
		edRows, err := tx.QueryContext(ctx, `SELECT e.id,COALESCE(v.source_file_id,'')
FROM edition e LEFT JOIN variant v ON v.library_id=e.library_id AND v.edition_id=e.id
WHERE e.library_id=? AND e.item_id=? ORDER BY e.id`, libraryID, sec.id)
		if err != nil {
			return "", 0, err
		}
		edMap := make(map[string]*secEdition)
		var edOrder []string
		for edRows.Next() {
			var edID, sfid string
			if err := edRows.Scan(&edID, &sfid); err != nil {
				_ = edRows.Close()
				return "", 0, err
			}
			entry, ok := edMap[edID]
			if !ok {
				entry = &secEdition{id: edID}
				edMap[edID] = entry
				edOrder = append(edOrder, edID)
			}
			if sfid != "" {
				entry.fileIDs = append(entry.fileIDs, sfid)
			}
		}
		if err := errors.Join(edRows.Err(), edRows.Close()); err != nil {
			return "", 0, err
		}

		for _, edID := range edOrder {
			ed := edMap[edID]
			allDuplicate := len(ed.fileIDs) > 0
			for _, sfid := range ed.fileIDs {
				if _, exists := primaryFiles[sfid]; !exists {
					allDuplicate = false
					break
				}
			}
			if allDuplicate {
				if _, err := tx.ExecContext(ctx, `UPDATE file_item_mapping SET active=0
WHERE library_id=? AND item_id=? AND variant_id IN (SELECT id FROM variant WHERE library_id=? AND edition_id=?)`,
					libraryID, sec.id, libraryID, edID); err != nil {
					return "", 0, err
				}
				continue
			}
			// Trigger ordering is strict: edition.item_id MUST be updated before
			// file_item_mapping.item_id so file_item_mapping_validate_update passes.
			if _, err := tx.ExecContext(ctx, `UPDATE edition SET item_id=?,is_default=0 WHERE library_id=? AND id=?`,
				primary.id, libraryID, edID); err != nil {
				return "", 0, err
			}
			if _, err := tx.ExecContext(ctx, `UPDATE file_item_mapping SET item_id=?
WHERE library_id=? AND item_id=? AND variant_id IN (SELECT id FROM variant WHERE library_id=? AND edition_id=?)`,
				primary.id, libraryID, sec.id, libraryID, edID); err != nil {
				return "", 0, err
			}
			if err := mergeUserWatchProgressTx(ctx, tx, libraryID, primary.id, sec.id, edID); err != nil {
				return "", 0, err
			}
			for _, sfid := range ed.fileIDs {
				primaryFiles[sfid] = struct{}{}
			}
		}

		if err := mergeUserItemStateTx(ctx, tx, libraryID, primary.id, sec.id); err != nil {
			return "", 0, err
		}
		if _, err := tx.ExecContext(ctx, `UPDATE item_structure SET superseded_by=?,structure_revision=structure_revision+1 WHERE library_id=? AND item_id=?`,
			primary.id, libraryID, sec.id); err != nil {
			return "", 0, err
		}
		if _, err := tx.ExecContext(ctx, `UPDATE library_item SET revision=revision+1 WHERE library_id=? AND id=?`, libraryID, sec.id); err != nil {
			return "", 0, err
		}
		if actor > 0 {
			if err := publishCatalogChange(ctx, tx, actor, libraryID, "catalog.item.superseded", catalogChange{ItemID: sec.id, Revision: sec.revision + 1}); err != nil {
				return "", 0, err
			}
		}
		mergedCount++
	}

	if err := recomputeDefaultEditionTx(ctx, tx, libraryID, primary.id); err != nil {
		return "", 0, err
	}
	// Preserve primary.revision so library_item.revision == item_provider_match.revision
	// remains intact for collection and person filmography joins.
	if _, err := tx.ExecContext(ctx, `UPDATE item_structure SET structure_revision=structure_revision+1 WHERE library_id=? AND item_id=?`,
		libraryID, primary.id); err != nil {
		return "", 0, err
	}
	if actor > 0 {
		if err := publishCatalogChange(ctx, tx, actor, libraryID, "catalog.item.updated", catalogChange{ItemID: primary.id, Revision: primary.revision}); err != nil {
			return "", 0, err
		}
	}
	return primary.id, mergedCount, nil
}

// consolidateAllDuplicateMoviesTx scans every active library for duplicate TMDB
// movie matches and merges each group safely inside the migration transaction.
func consolidateAllDuplicateMoviesTx(ctx context.Context, tx *sql.Tx) error {
	rows, err := tx.QueryContext(ctx, `SELECT pm.library_id,pm.external_id
FROM item_provider_match pm
JOIN library_item i ON i.library_id=pm.library_id AND i.id=pm.item_id
JOIN item_structure st ON st.library_id=i.library_id AND st.item_id=i.id
WHERE pm.provider='tmdb' AND pm.entity_kind='movie'
 AND i.archived_at IS NULL AND st.superseded_by IS NULL AND i.kind IN ('movie','video')
GROUP BY pm.library_id,pm.external_id
HAVING COUNT(*)>1
ORDER BY pm.library_id,pm.external_id`)
	if err != nil {
		return err
	}
	type dupGroup struct {
		libraryID  string
		externalID int64
	}
	var groups []dupGroup
	for rows.Next() {
		var g dupGroup
		if err := rows.Scan(&g.libraryID, &g.externalID); err != nil {
			_ = rows.Close()
			return err
		}
		groups = append(groups, g)
	}
	if err := errors.Join(rows.Err(), rows.Close()); err != nil {
		return err
	}
	for _, g := range groups {
		if _, _, err := mergeDuplicateMoviesForExternalIDTx(ctx, tx, 0, g.libraryID, g.externalID); err != nil {
			return err
		}
	}
	return nil
}
