package medialibrary

import (
	"context"
	"database/sql"
	"encoding/json"
	"fmt"
	"strings"
	"unicode"
	"unicode/utf8"
)

// A stored match can outlive the library's online metadata policy. Only
// index credits from the same policy modes and item kinds as VisibleProviderMatch.
const providerCreditCTE = `WITH credit AS (
SELECT pm.library_id,pm.item_id,
json_extract(c.value,'$.fields.name[0]') name,
CASE json_extract(c.value,'$.kind') WHEN 'actor' THEN '演员' WHEN 'director' THEN '导演' WHEN 'writer' THEN '编剧' END role,
(SELECT json_extract(e.value,'$.value') FROM json_each(c.value,'$.externalIds') e WHERE json_extract(e.value,'$.provider')='tmdb' LIMIT 1) external_id
FROM item_provider_match pm
JOIN library_metadata_policy p ON p.library_id=pm.library_id AND p.mode IN ('local_first_online','online_first')
JOIN library_item i ON i.library_id=pm.library_id AND i.id=pm.item_id AND (pm.entity_kind=i.kind OR (i.kind='video' AND pm.entity_kind='movie'))
JOIN json_each(pm.document_json,'$.item.credits') c
WHERE json_extract(c.value,'$.kind') IN ('actor','director','writer')
)`

const personSearchCTE = providerCreditCTE + `, identity AS (
SELECT library_id,'tmdb_person_'||external_id id,name FROM credit
WHERE external_id IS NOT NULL AND name IS NOT NULL AND name<>'' GROUP BY library_id,id,name
), visible AS (
SELECT c.library_id,'tmdb_person_'||c.external_id id,min(c.item_id) item_id FROM credit c
JOIN item_structure st ON st.library_id=c.library_id AND st.item_id=c.item_id AND st.superseded_by IS NULL
JOIN library_item i ON i.library_id=c.library_id AND i.id=c.item_id
JOIN library l ON l.id=i.library_id
WHERE i.kind IN ('movie','series','video') AND ` + libraryContentKindFence + `
GROUP BY c.library_id,'tmdb_person_'||c.external_id
), person AS (
SELECT x.library_id,x.id,x.name,v.item_id FROM identity x
JOIN visible v ON v.library_id=x.library_id AND v.id=x.id
)`

type PersonCandidate struct {
	ID, LibraryID, Name string
	Roles               []string
	PreviewTitle        string
}

type PersonCandidateOptions struct {
	LibraryID string
	Query     string
	AfterID   string
	Limit     int
}

func (store *Store) ListPersonCandidates(ctx context.Context, viewer uint, options PersonCandidateOptions) (*PersonCandidatePage, error) {
	if viewer == 0 || options.Limit < 1 || options.Limit > 100 || len(options.LibraryID) > 128 || len(options.AfterID) > 200 ||
		utf8.RuneCountInString(options.Query) > 200 || len(options.Query) > 800 || strings.IndexFunc(options.Query, unicode.IsControl) >= 0 {
		return nil, fmt.Errorf("%w: person candidate options", ErrInvalid)
	}
	pattern := "%" + escapeCatalogLike(options.Query) + "%"
	rows, err := store.db.QueryContext(ctx, personSearchCTE+` SELECT p.id,p.library_id,p.name,
COALESCE(json_extract(pm.document_json,'$.item.fields.title[0]'),i.title),
(SELECT json_group_array(role) FROM (SELECT DISTINCT c.role role FROM credit c
WHERE c.library_id=p.library_id AND 'tmdb_person_'||c.external_id=p.id AND c.role IS NOT NULL AND c.role<>'' ORDER BY c.role LIMIT 20))
FROM person p
JOIN library_item i ON i.library_id=p.library_id AND i.id=p.item_id
LEFT JOIN item_provider_match pm ON pm.library_id=i.library_id AND pm.item_id=i.id AND pm.revision=i.revision
JOIN library l ON l.id=p.library_id LEFT JOIN library_member m ON m.library_id=l.id AND m.user_id=? AND m.revoked_at IS NULL
WHERE `+libraryVisibility+` AND l.archived_at IS NULL AND (?='' OR p.library_id=?) AND p.id>? AND (?='' OR p.name LIKE ? ESCAPE '\')
ORDER BY p.id LIMIT ?`, viewer, viewer, options.LibraryID, options.LibraryID, options.AfterID, options.Query, pattern, options.Limit+1)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	page := &PersonCandidatePage{Items: make([]PersonCandidate, 0, options.Limit)}
	for rows.Next() {
		var candidate PersonCandidate
		var roles string
		if err := rows.Scan(&candidate.ID, &candidate.LibraryID, &candidate.Name, &candidate.PreviewTitle, &roles); err != nil {
			return nil, err
		}
		if roles != "" {
			if err := json.Unmarshal([]byte(roles), &candidate.Roles); err != nil {
				return nil, err
			}
		}
		if len(page.Items) == options.Limit {
			page.HasMore = true
			break
		}
		page.Items = append(page.Items, candidate)
	}
	return page, rows.Err()
}

type PersonCandidatePage struct {
	Items   []PersonCandidate
	HasMore bool
}

func (store *Store) ListPersonWorkCandidates(ctx context.Context, viewer uint, libraryID, personID, afterID string, limit int) (*BrowseCandidatePage, error) {
	if limit < 1 || limit > 100 || len(afterID) > 200 {
		return nil, ErrInvalid
	}
	if _, err := activeCatalogLibrary(ctx, store.db, viewer, libraryID); err != nil {
		return nil, err
	}
	rows, err := store.db.QueryContext(ctx, providerCreditCTE+` SELECT DISTINCT i.id,i.library_id,i.kind,i.revision,st.match_state,st.structure_revision,st.first_added_at,st.series_updated_at
FROM credit c JOIN library_item i ON i.library_id=c.library_id AND i.id=c.item_id
JOIN item_structure st ON st.library_id=i.library_id AND st.item_id=i.id AND st.superseded_by IS NULL
JOIN library l ON l.id=i.library_id
WHERE c.library_id=? AND 'tmdb_person_'||c.external_id=? AND i.kind IN ('movie','series','video') AND `+libraryContentKindFence+` AND i.id>? ORDER BY i.id LIMIT ?`,
		libraryID, personID, afterID, limit+1)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	page := &BrowseCandidatePage{Items: make([]BrowseCandidate, 0, limit)}
	for rows.Next() {
		var candidate BrowseCandidate
		var updated sql.NullInt64
		if err := rows.Scan(&candidate.ID, &candidate.LibraryID, &candidate.Kind, &candidate.Revision, &candidate.MatchState,
			&candidate.StructureRevision, &candidate.FirstAddedAt, &updated); err != nil {
			return nil, err
		}
		if len(page.Items) == limit {
			page.HasMore = true
			break
		}
		if updated.Valid {
			candidate.SeriesUpdatedAt = &updated.Int64
		}
		page.Items = append(page.Items, candidate)
	}
	return page, rows.Err()
}

func (store *Store) ListPersonRoleLabels(ctx context.Context, viewer uint, libraryID, personID string) ([]string, error) {
	if _, err := activeCatalogLibrary(ctx, store.db, viewer, libraryID); err != nil {
		return nil, err
	}
	rows, err := store.db.QueryContext(ctx, providerCreditCTE+` SELECT DISTINCT role FROM credit
WHERE library_id=? AND 'tmdb_person_'||external_id=? AND role IS NOT NULL AND role<>'' ORDER BY role LIMIT 20`, libraryID, personID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	roles := make([]string, 0, 8)
	for rows.Next() {
		var role string
		if err := rows.Scan(&role); err != nil {
			return nil, err
		}
		roles = append(roles, role)
	}
	return roles, rows.Err()
}
