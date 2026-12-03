package medialibrary

import (
	"context"
	"database/sql"
	"fmt"
	"strconv"
	"strings"
)

// MemberPage is an owner-only projection of active grants, not a user directory.
// A page and its library revision are read by the same SQLite statement.
type MemberPage struct {
	Items           []MemberGrant
	NextCursor      string
	LibraryRevision int64
	Archived        bool
}

func memberListCursor(value string) (int64, uint, error) {
	if value == "" {
		return 0, 0, nil
	}
	parts := strings.Split(value, ":")
	if len(parts) != 2 || len(value) > 64 {
		return 0, 0, ErrInvalid
	}
	revision, err := strconv.ParseInt(parts[0], 10, 64)
	if err != nil || revision < 1 || strconv.FormatInt(revision, 10) != parts[0] {
		return 0, 0, ErrInvalid
	}
	user, err := strconv.ParseUint(parts[1], 10, 32)
	if err != nil || user < 1 || strconv.FormatUint(user, 10) != parts[1] {
		return 0, 0, ErrInvalid
	}
	return revision, uint(user), nil
}

// ListLibraryMembers never enumerates accounts and rechecks ownership in the
// query itself. The cursor fences changes to the library revision between pages.
func (store *Store) ListLibraryMembers(ctx context.Context, actor uint, libraryID, cursor string, limit int) (*MemberPage, error) {
	if actor == 0 {
		return nil, ErrForbidden
	}
	if limit == 0 {
		limit = 50
	}
	if limit < 1 || limit > 100 {
		return nil, ErrInvalid
	}
	expectedRevision, afterUser, err := memberListCursor(cursor)
	if err != nil {
		return nil, err
	}
	rows, err := store.db.QueryContext(ctx, `SELECT l.revision, l.archived_at, m.user_id, m.role, m.revision, m.created_at
FROM library l LEFT JOIN library_member m ON m.library_id=l.id AND m.revoked_at IS NULL AND m.user_id>?
WHERE l.id=? AND l.owner_user_id=? ORDER BY m.user_id LIMIT ?`, afterUser, libraryID, actor, limit+1)
	if err != nil {
		return nil, err
	}
	defer func() { _ = rows.Close() }()
	page := &MemberPage{Items: make([]MemberGrant, 0, limit)}
	found := false
	for rows.Next() {
		found = true
		var archived, userID, memberRevision, createdAt sql.NullInt64
		var role sql.NullString
		if err := rows.Scan(&page.LibraryRevision, &archived, &userID, &role, &memberRevision, &createdAt); err != nil {
			return nil, err
		}
		page.Archived = archived.Valid
		if expectedRevision != 0 && expectedRevision != page.LibraryRevision {
			return nil, ErrRevisionConflict
		}
		if !userID.Valid {
			continue
		}
		if userID.Int64 < 1 || userID.Int64 > 0xffffffff || !role.Valid ||
			(role.String != string(RoleViewer) && role.String != string(RoleEditor)) || !memberRevision.Valid || memberRevision.Int64 < 1 || !createdAt.Valid {
			return nil, fmt.Errorf("%w: invalid member", ErrInvalid)
		}
		if len(page.Items) == limit {
			page.NextCursor = fmt.Sprintf("%d:%d", page.LibraryRevision, page.Items[len(page.Items)-1].UserID)
			break
		}
		page.Items = append(page.Items, MemberGrant{LibraryID: libraryID, UserID: uint(userID.Int64), Role: MemberRole(role.String),
			Revision: memberRevision.Int64, LibraryRevision: page.LibraryRevision, CreatedAt: createdAt.Int64})
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	if !found {
		return nil, ErrNotFound
	}
	return page, nil
}
