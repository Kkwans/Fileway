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

// Each match identifies a particular work, not a publishable person. Its
// current source must authorize the credit before any display fields are read.
type PersonCandidate struct {
	ID   string
	Work BrowseCandidate
	// An upper bound for deciding whether to look for more role evidence.
	// Never expose this count or use it as evidence of an occupation.
	RoleCount int
}

type PersonCandidateOptions struct {
	LibraryID, Query                 string
	AfterID, AfterLibrary, AfterItem string
	OnlyOwned                        bool
	Limit                            int
}

func (store *Store) ListPersonCandidates(ctx context.Context, viewer uint, options PersonCandidateOptions) (*PersonCandidatePage, error) {
	if viewer == 0 || options.Limit < 1 || options.Limit > 100 || len(options.LibraryID) > 128 || len(options.AfterID) > 200 ||
		len(options.AfterLibrary) > 128 || len(options.AfterItem) > 200 ||
		utf8.RuneCountInString(options.Query) > 200 || len(options.Query) > 800 || strings.IndexFunc(options.Query, unicode.IsControl) >= 0 {
		return nil, fmt.Errorf("%w: person candidate options", ErrInvalid)
	}
	pattern := "%" + escapeCatalogLike(options.Query) + "%"
	// A v1 cursor with only AfterID has already consumed all libraries for
	// that ID. AfterItem is set only while looking for a visible matching work.
	rows, err := store.db.QueryContext(ctx, providerCreditCTE+`, person AS (
SELECT 'tmdb_person_'||external_id id,library_id,item_id FROM credit
WHERE external_id IS NOT NULL AND name<>'' AND name LIKE ? ESCAPE '\'
), occupations AS (
SELECT hit.library_id,hit.id,count(DISTINCT c.role) role_count
FROM (SELECT DISTINCT library_id,id FROM person) hit
JOIN credit c ON c.library_id=hit.library_id AND 'tmdb_person_'||c.external_id=hit.id
GROUP BY hit.library_id,hit.id
) SELECT DISTINCT p.id,i.library_id,i.id,i.kind,i.revision,st.match_state,st.structure_revision,st.first_added_at,st.series_updated_at,o.role_count
FROM person p
JOIN occupations o ON o.library_id=p.library_id AND o.id=p.id
JOIN library_item i ON i.library_id=p.library_id AND i.id=p.item_id
JOIN item_structure st ON st.library_id=i.library_id AND st.item_id=i.id AND st.superseded_by IS NULL
JOIN library l ON l.id=i.library_id LEFT JOIN library_member m ON m.library_id=l.id AND m.user_id=? AND m.revoked_at IS NULL
WHERE `+libraryVisibility+` AND l.archived_at IS NULL AND (?=0 OR l.owner_user_id=?) AND (?='' OR i.library_id=?)
AND i.kind IN ('movie','series','video') AND `+libraryContentKindFence+`
AND (p.id>? OR (p.id=? AND ?<>'' AND (i.library_id>? OR (i.library_id=? AND ?<>'' AND i.id>?))))
ORDER BY p.id,i.library_id,i.id LIMIT ?`, pattern, viewer, viewer, options.OnlyOwned, viewer, options.LibraryID, options.LibraryID,
		options.AfterID, options.AfterID, options.AfterLibrary, options.AfterLibrary, options.AfterLibrary, options.AfterItem, options.AfterItem, options.Limit+1)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	page := &PersonCandidatePage{Items: make([]PersonCandidate, 0, options.Limit)}
	for rows.Next() {
		var candidate PersonCandidate
		work := &candidate.Work
		var updated sql.NullInt64
		if err := rows.Scan(&candidate.ID, &work.LibraryID, &work.ID, &work.Kind, &work.Revision, &work.MatchState,
			&work.StructureRevision, &work.FirstAddedAt, &updated, &candidate.RoleCount); err != nil {
			return nil, err
		}
		if updated.Valid {
			work.SeriesUpdatedAt = &updated.Int64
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
	return store.ListPersonWorkCandidatesExceptRoles(ctx, viewer, libraryID, personID, afterID, limit, nil)
}

// Once previews are full, only fetch works that might prove another occupation.
func (store *Store) ListPersonWorkCandidatesExceptRoles(ctx context.Context, viewer uint, libraryID, personID, afterID string, limit int, knownRoles []string) (*BrowseCandidatePage, error) {
	if limit < 1 || limit > 100 || len(afterID) > 200 {
		return nil, ErrInvalid
	}
	if _, err := activeCatalogLibrary(ctx, store.db, viewer, libraryID); err != nil {
		return nil, err
	}
	query := providerCreditCTE + ` SELECT DISTINCT i.id,i.library_id,i.kind,i.revision,st.match_state,st.structure_revision,st.first_added_at,st.series_updated_at
FROM credit c JOIN library_item i ON i.library_id=c.library_id AND i.id=c.item_id
JOIN item_structure st ON st.library_id=i.library_id AND st.item_id=i.id AND st.superseded_by IS NULL
JOIN library l ON l.id=i.library_id
WHERE c.library_id=? AND 'tmdb_person_'||c.external_id=? AND i.kind IN ('movie','series','video') AND ` + libraryContentKindFence + ` AND i.id>?`
	args := []any{libraryID, personID, afterID}
	if len(knownRoles) > 0 {
		encoded, err := json.Marshal(knownRoles)
		if err != nil {
			return nil, err
		}
		query += ` AND c.role NOT IN (SELECT value FROM json_each(?))`
		args = append(args, string(encoded))
	}
	rows, err := store.db.QueryContext(ctx, query+` ORDER BY i.id LIMIT ?`, append(args, limit+1)...)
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
