package medialibrary

import (
	"database/sql"
	"testing"

	"github.com/Kkwans/nas-file-browser/backend/mediametadata"
)

func TestLegacySeasonRepairKeepsEpisodePlaybackIdentity(t *testing.T) {
	for _, observed := range []bool{false, true} {
		label := "incomplete-enumeration"
		if observed {
			label = "confirmed-disjoint-positions"
		}
		t.Run(label, func(t *testing.T) {
			ctx := t.Context()
			store := openTestStore(t)
			library := createLibrary(t, store, 7, "Fixture")
			binding := createBoundSource(t, store, library)
			_, lease := testScan(t, store, binding, "series-repair")
			connection := fixtureProvider(t, store, 7, false, "user", "series-repair-provider")
			sidecar := DirectorySidecar{Status: "missing"}
			checkpoint := ScanCheckpoint{Version: 1, Phase: "enumerate"}
			commit := func(input DirectoryContextObservation, sequence int64) *DirectoryContextRef {
				t.Helper()
				input.TVShow, input.Season = sidecar, sidecar
				checkpoint.Sequence = sequence
				reference, err := store.CommitScanContext(ctx, 7, *lease, input, checkpoint)
				if err != nil {
					t.Fatal(err)
				}
				return reference
			}
			root := commit(DirectoryContextObservation{Locator: []byte("/videos/")}, 1)
			directory := "/videos/Legacy S02"
			input := DirectoryContextObservation{Locator: []byte(directory), Parent: *root,
				Episodes: &DirectoryEpisodeEvidence{Title: "Legacy", Season: 2, Numbers: []int{1}}}
			reference := commit(input, 2)
			before, err := readDirectoryContext(store.db.QueryRow(`SELECT `+directoryContextColumns+` FROM directory_context WHERE id=?`, reference.ID))
			if err != nil || before.SeriesID == "" || before.SeasonID == "" {
				t.Fatalf("legacy context: %+v, %v", before, err)
			}
			file := testObservation("native", directory+"/Legacy.S02E01.mkv")
			name := mediametadata.ParseName("Legacy.S02E01.mkv")
			file.InitialTitle, file.NFOStatus, file.DirectoryContext, file.ParsedName = name.Title, "missing", *reference, &name
			checkpoint = testCheckpoint(file, 3, 1)
			episode, err := store.CommitScanObservation(ctx, 7, *lease, file, checkpoint)
			if err != nil {
				t.Fatal(err)
			}
			active, err := store.CreateCatalogItem(ctx, 7, library.ID, NewCatalogItem{Kind: "series", Title: "Legacy"})
			if err != nil {
				t.Fatal(err)
			}
			var targetSeason, targetOrder string
			if err := store.WithTx(ctx, func(tx *sql.Tx) error {
				var err error
				targetSeason, targetOrder, err = ensureSeasonTx(ctx, tx, 7, binding.Ref(), active.ID, 2)
				if err != nil {
					return err
				}
				for _, id := range []string{before.SeriesID, active.ID} {
					if _, err := tx.Exec(`INSERT INTO item_provider_match(library_id,item_id,connection_id,provider,entity_kind,external_id,language,document_json,fetched_at,revision)
SELECT library_id,id,?,'tmdb','series',84958,'en','{}',1,revision FROM library_item WHERE library_id=? AND id=?`, connection.ID, library.ID, id); err != nil {
						return err
					}
				}
				if _, err := tx.Exec(`UPDATE item_structure SET superseded_by=? WHERE library_id=? AND item_id=?`, active.ID, library.ID, before.SeriesID); err != nil {
					return err
				}
				if _, err := tx.Exec(`UPDATE directory_context SET local_series_id=? WHERE library_id=? AND id=?`, active.ID, library.ID, reference.ID); err != nil {
					return err
				}
				_, err = tx.Exec(`INSERT INTO user_watch_progress(user_id,library_id,item_id,source_file_id,edition_id,variant_id,file_revision,identity_epoch,edition_revision,mapping_revision,native_stamp,session_id,reset_revision,position_ms,updated_at)
SELECT 7,e.library_id,e.item_id,v.source_file_id,e.id,v.id,1,1,1,1,'fixture','fixture',0,32000,1
FROM edition e JOIN variant v ON v.library_id=e.library_id AND v.edition_id=e.id WHERE e.library_id=? AND e.item_id=?`, library.ID, episode.ItemID)
				return err
			}); err != nil {
				t.Fatal(err)
			}
			if !observed {
				input.Episodes.Numbers = []int{2}
			}
			afterRef := commit(input, 4)
			after, err := readDirectoryContext(store.db.QueryRow(`SELECT `+directoryContextColumns+` FROM directory_context WHERE id=?`, afterRef.ID))
			if err != nil {
				t.Fatal(err)
			}
			var parent, indexed string
			var savedPosition int
			if err := store.db.QueryRow(`SELECT parent_id FROM library_item WHERE library_id=? AND id=?`, library.ID, episode.ItemID).Scan(&parent); err != nil {
				t.Fatal(err)
			}
			if err := store.db.QueryRow(`SELECT COALESCE(MAX(episode_id),'') FROM episode_position WHERE library_id=? AND order_id=? AND season_number=2`, library.ID, targetOrder).Scan(&indexed); err != nil {
				t.Fatal(err)
			}
			if err := store.db.QueryRow(`SELECT position_ms FROM user_watch_progress WHERE library_id=? AND item_id=?`, library.ID, episode.ItemID).Scan(&savedPosition); err != nil || savedPosition != 32000 {
				t.Fatalf("watch progress changed: %d, %v", savedPosition, err)
			}
			if observed {
				if after.SeriesID != active.ID || after.SeasonID != targetSeason || parent != targetSeason || indexed != episode.ItemID {
					t.Fatalf("season did not reconnect to the existing episode: %+v, %s, %s", after, parent, indexed)
				}
			} else if after.SeriesProblem != "conflict" || parent != before.SeasonID || indexed != "" {
				t.Fatalf("incomplete observations must not move old episodes: %+v, %s, %s", after, parent, indexed)
			}
		})
	}
}
