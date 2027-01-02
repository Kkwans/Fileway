package medialibrary

import (
	"database/sql"
	"path/filepath"
	"testing"
	"time"

	"github.com/Kkwans/nas-file-browser/backend/mediametadata"
)

func TestVariantSourceAndResolutionParsing(t *testing.T) {
	cases := []struct {
		loc     string
		label   string
		isLocal bool
		res     string
		rank    int
	}{
		{"/home/Kkwans/Movie/X-Men.2014.2160p.mkv", "本地来源", true, "4K", 2160},
		{"/home/Kkwans/Movie/115/X战警/X-Men.2014.1080p.mp4", "115 网盘", false, "1080P", 1080},
		{"/mnt/rclone/Movies/Demo.720p.mkv", "网盘来源", false, "720P", 720},
		{"/home/Kkwans/Movie/Plain.mkv", "本地来源", true, "", 0},
	}
	for _, tc := range cases {
		label, local := VariantSourceLabel([]byte(tc.loc))
		if label != tc.label || local != tc.isLocal {
			t.Fatalf("VariantSourceLabel(%q) = (%q, %v), want (%q, %v)", tc.loc, label, local, tc.label, tc.isLocal)
		}
		res, rank := VariantResolution([]byte(tc.loc))
		gotRes := ""
		if res != nil {
			gotRes = *res
		}
		if gotRes != tc.res || rank != tc.rank {
			t.Fatalf("VariantResolution(%q) = (%q, %d), want (%q, %d)", tc.loc, gotRes, rank, tc.res, tc.rank)
		}
	}
}

func seedMovieWithFile(t *testing.T, store *Store, libraryID, itemID, sourceID, bindingID, locator string, sizeBytes int64, createdAt int64) (editionID, variantID, fileID string) {
	t.Helper()
	ctx := t.Context()
	fileID = "sf_" + itemID
	editionID = "ed_" + itemID
	variantID = "var_" + itemID
	mapID := "map_" + itemID
	err := store.WithTx(ctx, func(tx *sql.Tx) error {
		if _, err := tx.ExecContext(ctx, `INSERT INTO source_file(id,source_id,object_key,locator,source_version,size_bytes,observed_at)
VALUES(?,?,?,?,?,?,?)`, fileID, sourceID, []byte("obj_"+itemID), []byte(locator), "v1", sizeBytes, createdAt); err != nil {
			return err
		}
		if _, err := tx.ExecContext(ctx, `INSERT INTO library_file(library_id,source_file_id,source_id,root_locator,locator,observed_at,binding_epoch)
SELECT library_id,?,source_id,root_locator,?,?,proof_epoch FROM library_source WHERE binding_id=?`, fileID, []byte(locator), createdAt, bindingID); err != nil {
			return err
		}
		if _, err := tx.ExecContext(ctx, `INSERT INTO library_item(id,library_id,kind,title,revision,created_at) VALUES(?,?,'video',?,1,?)`,
			itemID, libraryID, "X战警：逆转未来", createdAt); err != nil {
			return err
		}
		if _, err := tx.ExecContext(ctx, `INSERT INTO edition(id,library_id,item_id,name,is_default) VALUES(?,?,?,'默认版本',1)`,
			editionID, libraryID, itemID); err != nil {
			return err
		}
		if _, err := tx.ExecContext(ctx, `INSERT INTO variant(id,library_id,edition_id,source_file_id) VALUES(?,?,?,?)`,
			variantID, libraryID, editionID, fileID); err != nil {
			return err
		}
		if _, err := tx.ExecContext(ctx, `INSERT INTO file_item_mapping(id,library_id,source_file_id,item_id,variant_id,binding_id,binding_epoch,role,confirmed_by,active)
SELECT ?,?,?,?,?,binding_id,proof_epoch,'single','local',1 FROM library_source WHERE binding_id=?`,
			mapID, libraryID, fileID, itemID, variantID, bindingID); err != nil {
			return err
		}
		return nil
	})
	if err != nil {
		t.Fatal(err)
	}
	return editionID, variantID, fileID
}

func seedLocalSourceBinding(t *testing.T, store *Store, actor uint, libraryID string) (sourceID, bindingID string) {
	t.Helper()
	ctx := t.Context()
	sourceID = "src_" + libraryID
	bindingID = "bind_" + libraryID
	digest := make([]byte, 32)
	digest[0] = 1
	err := store.WithTx(ctx, func(tx *sql.Tx) error {
		if _, err := tx.ExecContext(ctx, `INSERT INTO source(id,owner_user_id,kind,configuration_ref,created_at) VALUES(?,?,'local','cfg',1)`,
			sourceID, actor); err != nil {
			return err
		}
		if _, err := tx.ExecContext(ctx, `INSERT INTO library_source(binding_id,library_id,source_id,root_locator,revision,active_proof_version,proof_version,proof_epoch,mapping_digest,root_identity_kind,root_identity,attested_at)
VALUES(?,?,?,?,1,1,1,1,?,'native',?,1)`, bindingID, libraryID, sourceID, []byte("/home/Movies"), digest, []byte("root-id")); err != nil {
			return err
		}
		return nil
	})
	if err != nil {
		t.Fatal(err)
	}
	return sourceID, bindingID
}

func TestConfirmProviderMatchMergesDuplicateMoviesAndPreservesState(t *testing.T) {
	store := openTestStore(t)
	ctx := t.Context()
	library := createLibrary(t, store, 7, "电影")
	connection := fixtureProvider(t, store, 7, false, "user", "merge-conn")
	if _, err := store.SetLibraryMetadataPolicy(ctx, 7, library.ID, "merge-policy", 0,
		LibraryMetadataPolicy{Mode: MetadataLocalFirst, ConnectionID: connection.ID, Language: "zh-CN", Region: "CN"}); err != nil {
		t.Fatal(err)
	}
	authority, err := store.CheckProviderUse(ctx, 7, library.ID, connection.ID)
	if err != nil {
		t.Fatal(err)
	}
	sourceID, bindingID := seedLocalSourceBinding(t, store, 7, library.ID)
	// First item is on 115 cloud 1080p; second is local 4K with favorite state.
	ed1, var1, _ := seedMovieWithFile(t, store, library.ID, "item_cloud", sourceID, bindingID, "/home/Movies/115/X战警/xmen.1080p.mp4", 4_000_000_000, 10)
	ed2, var2, _ := seedMovieWithFile(t, store, library.ID, "item_local", sourceID, bindingID, "/home/Movies/X战警/xmen.2160p.mkv", 18_000_000_000, 20)
	if err := store.WithTx(ctx, func(tx *sql.Tx) error {
		_, err := tx.ExecContext(ctx, `INSERT INTO user_item_state(user_id,library_id,item_id,favorite,watch_reset_revision,revision,updated_at) VALUES(7,?, 'item_cloud', 1, 0, 1, 100)`, library.ID)
		if err != nil {
			return err
		}
		_, err = tx.ExecContext(ctx, `INSERT INTO user_watch_progress(user_id,library_id,item_id,source_file_id,edition_id,variant_id,file_revision,identity_epoch,edition_revision,mapping_revision,native_stamp,session_id,reset_revision,position_ms,completed,updated_at)
VALUES(7,?,'item_local','sf_item_local',?,?,1,1,1,1,'st','sess',0,120000,0,200)`, library.ID, ed2, var2)
		return err
	}); err != nil {
		t.Fatal(err)
	}
	doc := ProviderMatchDocument{Item: mediametadata.Item{Kind: mediametadata.Movie, Fields: map[string][]string{"title": {"X战警：逆转未来"}}}}
	if _, err := store.ConfirmProviderMatch(ctx, 7, "match-cloud", ProviderMatchRequest{
		LibraryID: library.ID, ItemID: "item_cloud", ConnectionID: connection.ID, Kind: "movie",
		ExternalID: 127585, ItemRevision: 1, StructureRevision: 1,
	}, *authority, "zh-CN", time.Now().UnixMilli(), doc, ProviderMatchAudit{Source: "automatic"}); err != nil {
		t.Fatal(err)
	}
	merged, err := store.ConfirmProviderMatch(ctx, 7, "match-local", ProviderMatchRequest{
		LibraryID: library.ID, ItemID: "item_local", ConnectionID: connection.ID, Kind: "movie",
		ExternalID: 127585, ItemRevision: 1, StructureRevision: 1,
	}, *authority, "zh-CN", time.Now().UnixMilli(), doc, ProviderMatchAudit{Source: "automatic"})
	if err != nil {
		t.Fatal(err)
	}

	var activeCount int
	if err := store.db.QueryRow(`SELECT COUNT(*) FROM library_item i JOIN item_structure st ON st.library_id=i.library_id AND st.item_id=i.id
WHERE i.library_id=? AND st.superseded_by IS NULL`, library.ID).Scan(&activeCount); err != nil || activeCount != 1 {
		t.Fatalf("expected 1 active merged movie, got %d (err=%v)", activeCount, err)
	}
	var edCount int
	if err := store.db.QueryRow(`SELECT COUNT(*) FROM edition WHERE library_id=? AND item_id=?`, library.ID, merged.ItemID).Scan(&edCount); err != nil || edCount != 2 {
		t.Fatalf("expected 2 merged editions, got %d (err=%v)", edCount, err)
	}
	var defaultEd string
	if err := store.db.QueryRow(`SELECT id FROM edition WHERE library_id=? AND item_id=? AND is_default=1`, library.ID, merged.ItemID).Scan(&defaultEd); err != nil || defaultEd != ed2 {
		t.Fatalf("expected local 4K edition %s as default, got %s (err=%v)", ed2, defaultEd, err)
	}
	var fav int
	if err := store.db.QueryRow(`SELECT favorite FROM user_item_state WHERE user_id=7 AND library_id=? AND item_id=?`, library.ID, merged.ItemID).Scan(&fav); err != nil || fav != 1 {
		t.Fatalf("expected favorite preserved, got %d (err=%v)", fav, err)
	}
	var progressItem string
	if err := store.db.QueryRow(`SELECT item_id FROM user_watch_progress WHERE user_id=7 AND library_id=? AND edition_id=? AND variant_id=?`, library.ID, ed2, var2).Scan(&progressItem); err != nil || progressItem != merged.ItemID {
		t.Fatalf("expected watch progress on canonical item %s, got %s (err=%v)", merged.ItemID, progressItem, err)
	}
	var itemRev, matchRev int64
	if err := store.db.QueryRow(`SELECT i.revision, pm.revision FROM library_item i JOIN item_provider_match pm ON pm.library_id=i.library_id AND pm.item_id=i.id
WHERE i.library_id=? AND i.id=?`, library.ID, merged.ItemID).Scan(&itemRev, &matchRev); err != nil || itemRev != matchRev {
		t.Fatalf("expected library_item.revision (%d) == item_provider_match.revision (%d) (err=%v)", itemRev, matchRev, err)
	}
	var activeMaps int
	if err := store.db.QueryRow(`SELECT COUNT(*) FROM file_item_mapping WHERE library_id=? AND item_id=? AND active=1 AND variant_id IN (?,?)`, library.ID, merged.ItemID, var1, var2).Scan(&activeMaps); err != nil || activeMaps != 2 {
		t.Fatalf("expected 2 active mappings on canonical item, got %d (err=%v)", activeMaps, err)
	}
	// Also assert recomputeDefaultEditionTx succeeds when switching default to a lexicographically smaller edition ID.
	if err := store.WithTx(ctx, func(tx *sql.Tx) error {
		if _, err := tx.ExecContext(ctx, `INSERT INTO source_file(id,source_id,object_key,locator,source_version,size_bytes,observed_at)
VALUES('sf_aaa',?,X'616161',?,'v1',30000000000,30)`, sourceID, []byte("/home/Movies/aaa.2160p.mkv")); err != nil {
			return err
		}
		if _, err := tx.ExecContext(ctx, `INSERT INTO library_file(library_id,source_file_id,source_id,root_locator,locator,observed_at,binding_epoch)
SELECT library_id,'sf_aaa',source_id,root_locator,?,30,proof_epoch FROM library_source WHERE binding_id=?`, []byte("/home/Movies/aaa.2160p.mkv"), bindingID); err != nil {
			return err
		}
		if _, err := tx.ExecContext(ctx, `INSERT INTO edition(id,library_id,item_id,name,is_default) VALUES('ed_aaa',?,?, '4K版', 0)`, library.ID, merged.ItemID); err != nil {
			return err
		}
		if _, err := tx.ExecContext(ctx, `INSERT INTO variant(id,library_id,edition_id,source_file_id) VALUES('var_aaa',?,'ed_aaa','sf_aaa')`, library.ID); err != nil {
			return err
		}
		return recomputeDefaultEditionTx(ctx, tx, library.ID, merged.ItemID)
	}); err != nil {
		t.Fatalf("recomputeDefaultEditionTx lexicographically smaller default failed: %v", err)
	}
	var swappedDefault string
	if err := store.db.QueryRow(`SELECT id FROM edition WHERE library_id=? AND item_id=? AND is_default=1`, library.ID, merged.ItemID).Scan(&swappedDefault); err != nil || swappedDefault != "ed_aaa" {
		t.Fatalf("expected ed_aaa as new default, got %s (err=%v)", swappedDefault, err)
	}
	_ = ed1
}

func TestSchema29ConsolidatesExistingDuplicateMovies(t *testing.T) {
	path := filepath.Join(t.TempDir(), "catalog.db")
	store, err := Open(t.Context(), path)
	if err != nil {
		t.Fatal(err)
	}
	ctx := t.Context()
	library := createLibrary(t, store, 7, "电影")
	connection := fixtureProvider(t, store, 7, false, "user", "mig-conn")
	sourceID, bindingID := seedLocalSourceBinding(t, store, 7, library.ID)
	seedMovieWithFile(t, store, library.ID, "dup_a", sourceID, bindingID, "/home/Movies/115/X战警/a.1080p.mp4", 2_000_000_000, 1)
	seedMovieWithFile(t, store, library.ID, "dup_b", sourceID, bindingID, "/home/Movies/X战警/b.2160p.mkv", 9_000_000_000, 2)
	doc := `{"item":{"kind":"movie","fields":{"title":["X战警：逆转未来"]}}}`
	if err := store.WithTx(ctx, func(tx *sql.Tx) error {
		if _, err := tx.ExecContext(ctx, `INSERT INTO item_provider_match(library_id,item_id,connection_id,provider,entity_kind,external_id,language,document_json,fetched_at,revision)
VALUES(?, 'dup_a', ?, 'tmdb', 'movie', 127585, 'zh-CN', ?, 1, 1),
      (?, 'dup_b', ?, 'tmdb', 'movie', 127585, 'zh-CN', ?, 1, 1)`, library.ID, connection.ID, doc, library.ID, connection.ID, doc); err != nil {
			return err
		}
		_, err := tx.ExecContext(ctx, `PRAGMA user_version = 28`)
		return err
	}); err != nil {
		t.Fatal(err)
	}
	if err := store.Close(); err != nil {
		t.Fatal(err)
	}

	migrated, err := Open(ctx, path)
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = migrated.Close() }()
	var activeCount int
	if err := migrated.db.QueryRow(`SELECT COUNT(*) FROM library_item i JOIN item_structure st ON st.library_id=i.library_id AND st.item_id=i.id
WHERE i.library_id=? AND st.superseded_by IS NULL`, library.ID).Scan(&activeCount); err != nil || activeCount != 1 {
		t.Fatalf("expected migration to leave 1 active movie, got %d (err=%v)", activeCount, err)
	}
	var canonicalID string
	if err := migrated.db.QueryRow(`SELECT i.id FROM library_item i JOIN item_structure st ON st.library_id=i.library_id AND st.item_id=i.id
WHERE i.library_id=? AND st.superseded_by IS NULL`, library.ID).Scan(&canonicalID); err != nil || canonicalID != "dup_b" {
		t.Fatalf("expected local 4K dup_b as canonical, got %s (err=%v)", canonicalID, err)
	}
	var version int
	if err := migrated.db.QueryRow(`PRAGMA user_version`).Scan(&version); err != nil || version != SchemaVersion {
		t.Fatalf("expected schema %d, got %d (err=%v)", SchemaVersion, version, err)
	}
}
