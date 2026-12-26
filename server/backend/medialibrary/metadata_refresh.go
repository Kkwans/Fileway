package medialibrary

import (
	"context"
)

const metadataRefreshSeasonMissing = `(COALESCE(json_array_length(pm.document_json,'$.seasons'),0)=0 OR EXISTS (
SELECT 1 FROM episode_order eo
JOIN season_position sp ON sp.library_id=eo.library_id AND sp.order_id=eo.id
JOIN library_item season ON season.library_id=sp.library_id AND season.id=sp.season_id AND season.kind='season' AND season.parent_id=eo.series_id
WHERE eo.library_id=pm.library_id AND eo.series_id=pm.item_id AND eo.scheme='local'
AND NOT EXISTS (
SELECT 1 FROM json_each(pm.document_json,'$.seasons') document
WHERE CAST(document.value->>'$.seasonNumber' AS INTEGER)=sp.season_number)))`

const metadataRefreshEpisodeMissing = `(COALESCE(json_array_length(pm.document_json,'$.episodes'),0)=0 OR EXISTS (
SELECT 1 FROM episode_order eo
JOIN season_position sp ON sp.library_id=eo.library_id AND sp.order_id=eo.id
JOIN episode_position ep ON ep.library_id=eo.library_id AND ep.order_id=eo.id AND ep.season_number=sp.season_number
JOIN library_item season ON season.library_id=sp.library_id AND season.id=sp.season_id AND season.kind='season' AND season.parent_id=eo.series_id
JOIN library_item episode ON episode.library_id=ep.library_id AND episode.id=ep.episode_id AND episode.kind='episode' AND episode.parent_id=sp.season_id
WHERE eo.library_id=pm.library_id AND eo.series_id=pm.item_id AND eo.scheme='local'
AND NOT EXISTS (
SELECT 1 FROM json_each(pm.document_json,'$.episodes') document
WHERE CAST(document.value->>'$.seasonNumber' AS INTEGER)=sp.season_number
AND CAST(document.value->>'$.episodeNumber' AS INTEGER)=ep.episode_number)))`

type MetadataRefreshFieldState struct {
	Source        string
	Locked        bool
	ExplicitClear bool
}

type MetadataRefreshLibraryPreview struct {
	LibraryID                  string         `json:"libraryId"`
	TargetLanguage             string         `json:"targetLanguage"`
	Region                     string         `json:"region"`
	Mode                       string         `json:"mode"`
	PolicyRevision             int64          `json:"policyRevision"`
	MatchedItems               int            `json:"matchedItems"`
	LanguageMismatchItems      int            `json:"languageMismatchItems"`
	EpisodeMetadataItems       int            `json:"episodeMetadataItems"`
	AlreadyCurrentItems        int            `json:"alreadyCurrentItems"`
	LockedItems                int            `json:"lockedItems"`
	ExplicitClearItems         int            `json:"explicitClearItems"`
	NFOPreservedItems          int            `json:"nfoPreservedItems"`
	ProtectedFields            map[string]int `json:"protectedFields"`
	PreservedFields            map[string]int `json:"preservedFields"`
	CurrentLanguages           map[string]int `json:"currentLanguages"`
	FieldChangesRequirePreview bool           `json:"fieldChangesRequireItemPreview"`
	CanRefresh                 bool           `json:"canRefresh"`
}

func (store *Store) MetadataRefreshLibraryPreview(ctx context.Context, actor uint, libraryID, targetLanguage, mode string) (*MetadataRefreshLibraryPreview, error) {
	tx, err := store.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, err
	}
	defer tx.Rollback()
	if _, err := editableCatalogLibrary(ctx, tx, actor, libraryID); err != nil {
		return nil, err
	}
	preview := &MetadataRefreshLibraryPreview{
		LibraryID: libraryID, TargetLanguage: targetLanguage, Mode: mode,
		ProtectedFields: map[string]int{}, PreservedFields: map[string]int{}, CurrentLanguages: map[string]int{},
		FieldChangesRequirePreview: true,
	}
	rows, err := tx.QueryContext(ctx, `SELECT pm.language,
	CASE WHEN pm.entity_kind='series' AND (`+metadataRefreshSeasonMissing+` OR `+metadataRefreshEpisodeMissing+`) THEN 1 ELSE 0 END,
	EXISTS(SELECT 1 FROM item_field f WHERE f.library_id=pm.library_id AND f.item_id=pm.item_id AND f.locked=1),
	EXISTS(SELECT 1 FROM item_field f WHERE f.library_id=pm.library_id AND f.item_id=pm.item_id AND f.explicit_clear=1),
	EXISTS(SELECT 1 FROM item_field f WHERE f.library_id=pm.library_id AND f.item_id=pm.item_id AND f.source='nfo')
	FROM item_provider_match pm
	JOIN library l ON l.id=pm.library_id
	JOIN library_item i ON i.library_id=pm.library_id AND i.id=pm.item_id
	JOIN item_structure st ON st.library_id=i.library_id AND st.item_id=i.id AND st.superseded_by IS NULL
	WHERE pm.library_id=? AND `+libraryContentKindFence+``, libraryID)
	if err != nil {
		return nil, err
	}
	for rows.Next() {
		var language string
		var episodeMissing, locked, cleared, nfo int
		if err := rows.Scan(&language, &episodeMissing, &locked, &cleared, &nfo); err != nil {
			rows.Close()
			return nil, err
		}
		preview.MatchedItems++
		preview.EpisodeMetadataItems += episodeMissing
		if language == targetLanguage && episodeMissing == 0 {
			preview.AlreadyCurrentItems++
		} else {
			preview.LanguageMismatchItems++
		}
		key := language
		if key == "" {
			key = "未记录"
		}
		preview.CurrentLanguages[key]++
		preview.LockedItems += locked
		preview.ExplicitClearItems += cleared
		if mode != MetadataOnlineFirst {
			preview.NFOPreservedItems += nfo
		}
	}
	if err := rows.Err(); err != nil {
		rows.Close()
		return nil, err
	}
	if err := rows.Close(); err != nil {
		return nil, err
	}
	fieldRows, err := tx.QueryContext(ctx, `SELECT f.field,f.locked,f.explicit_clear,f.source FROM item_field f
	WHERE f.library_id=? AND EXISTS (
		SELECT 1 FROM item_provider_match pm
		JOIN library l ON l.id=pm.library_id
		JOIN library_item i ON i.library_id=pm.library_id AND i.id=pm.item_id
		JOIN item_structure st ON st.library_id=i.library_id AND st.item_id=i.id AND st.superseded_by IS NULL
		WHERE pm.library_id=f.library_id AND pm.item_id=f.item_id AND `+libraryContentKindFence+`)`, libraryID)
	if err != nil {
		return nil, err
	}
	defer fieldRows.Close()
	for fieldRows.Next() {
		var field, source string
		var locked, cleared int
		if err := fieldRows.Scan(&field, &locked, &cleared, &source); err != nil {
			return nil, err
		}
		if locked != 0 || cleared != 0 {
			preview.ProtectedFields[field]++
		}
		if source == "nfo" && mode != MetadataOnlineFirst {
			preview.PreservedFields[field]++
		}
	}
	if err := fieldRows.Err(); err != nil {
		return nil, err
	}
	preview.CanRefresh = preview.LanguageMismatchItems > 0
	return preview, tx.Commit()
}

func (store *Store) MetadataRefreshFieldStates(ctx context.Context, actor uint, libraryID, itemID string) (map[string]MetadataRefreshFieldState, error) {
	if _, err := editableCatalogLibrary(ctx, store.db, actor, libraryID); err != nil {
		return nil, err
	}
	rows, err := store.db.QueryContext(ctx, `SELECT field,source,locked,explicit_clear FROM item_field WHERE library_id=? AND item_id=?`, libraryID, itemID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	states := map[string]MetadataRefreshFieldState{}
	for rows.Next() {
		var name, source string
		var locked, cleared int
		if err := rows.Scan(&name, &source, &locked, &cleared); err != nil {
			return nil, err
		}
		states[name] = MetadataRefreshFieldState{Source: source, Locked: locked != 0, ExplicitClear: cleared != 0}
	}
	return states, rows.Err()
}

// SeriesNeedsEpisodeMetadata reports whether an already-matched series has local seasons or episodes
// that are missing from its stored provider match document.
func (store *Store) SeriesNeedsEpisodeMetadata(ctx context.Context, actor uint, libraryID, itemID string) (bool, error) {
	if _, err := activeCatalogLibrary(ctx, store.db, actor, libraryID); err != nil {
		return false, err
	}
	var missing bool
	err := store.db.QueryRowContext(ctx, `SELECT EXISTS(
		SELECT 1 FROM item_provider_match pm
		WHERE pm.library_id=? AND pm.item_id=? AND pm.entity_kind='series'
		AND (`+metadataRefreshSeasonMissing+` OR `+metadataRefreshEpisodeMissing+`)
	)`, libraryID, itemID).Scan(&missing)
	return missing, err
}
