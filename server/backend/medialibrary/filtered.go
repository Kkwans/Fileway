package medialibrary

import (
	"context"
)

func (store *Store) FilteredNonMediaVersions(ctx context.Context, actor uint, binding SourceBindingRef) (map[string]string, error) {
	if _, err := validateSourceBinding(ctx, store.db, actor, binding); err != nil {
		return nil, err
	}
	rows, err := store.db.QueryContext(ctx, `SELECT sf.locator,sf.source_version
FROM library_source ls
JOIN library_file lf ON lf.library_id=ls.library_id AND lf.source_id=ls.source_id AND lf.root_locator=ls.root_locator AND lf.binding_epoch=ls.proof_epoch
JOIN source_file sf ON sf.id=lf.source_file_id AND sf.source_id=ls.source_id
WHERE ls.binding_id=? AND ls.library_id=? AND ls.source_id=? AND ls.root_locator=? AND ls.proof_epoch=? AND ls.revision=? AND lf.missing_reason='filtered_non_media'`,
		binding.BindingID, binding.LibraryID, binding.SourceID, binding.RootLocator, binding.ProofEpoch, binding.BindingRevision)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	versions := make(map[string]string)
	for rows.Next() {
		var locator []byte
		var version string
		if err := rows.Scan(&locator, &version); err != nil {
			return nil, err
		}
		if len(versions) >= 100000 {
			return nil, nil
		}
		versions[string(locator)] = version
	}
	return versions, rows.Err()
}
