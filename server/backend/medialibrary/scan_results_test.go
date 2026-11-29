package medialibrary

import (
	"database/sql"
	"errors"
	"testing"
)

func TestListScanFileResultsReturnsAddedFilenameAndRejectsOtherUsers(t *testing.T) {
	store := openTestStore(t)
	ctx := t.Context()
	library := &Library{ID: "films", OwnerUserID: 7, Revision: 1}
	if err := store.WithTx(ctx, func(tx *sql.Tx) error { return addLibrary(ctx, tx, library.ID) }); err != nil {
		t.Fatal(err)
	}
	binding := createBoundSource(t, store, library)
	if err := store.WithTx(ctx, func(tx *sql.Tx) error {
		if _, err := tx.ExecContext(ctx, `INSERT INTO job(id,library_id,owner_user_id,kind,status,generation,attempt,checkpoint_json,created_at,updated_at) VALUES ('scan','films',7,'library.scan','completed',1,1,'{"version":1,"phase":"ready","mode":"full_cover"}',1,2)`); err != nil {
			return err
		}
		if _, err := tx.ExecContext(ctx, `INSERT INTO scan_job(job_id,library_id,source_id,root_locator,binding_revision,authorization_revision,rules_revision,operation_id,active) VALUES ('scan','films',?,?,?,?,?,?,0)`, binding.Source.ID, binding.RootLocator, binding.Revision, binding.LibraryRevision, 1, "operation"); err != nil {
			return err
		}
		if _, err := tx.ExecContext(ctx, `INSERT INTO source_file(id,source_id,object_key,locator,source_version,observed_at) VALUES ('file',?,X'6E6577',X'2F766964656F732F4E65772E6D6B76','v1',2)`, binding.Source.ID); err != nil {
			return err
		}
		_, err := tx.ExecContext(ctx, `INSERT INTO scan_file_result(job_id,library_id,generation,source_file_id,outcome) VALUES ('scan','films',1,'file','added')`)
		return err
	}); err != nil {
		t.Fatal(err)
	}
	page, err := store.ListScanFileResults(ctx, 7, "scan", 1, "added", "", 20)
	if err != nil || len(page.Items) != 1 || page.Items[0].Title != "New.mkv" || page.Items[0].Outcome != "added" {
		t.Fatal(page, err)
	}
	if page.Counts["added"] != 1 || page.Counts["changed"] != 0 || page.Counts["unchanged"] != 0 {
		t.Fatalf("unexpected counts: %+v", page.Counts)
	}
	if _, err := store.ListScanFileResults(ctx, 8, "scan", 1, "all", "", 20); !errors.Is(err, ErrNotFound) {
		t.Fatal(err)
	}
}
