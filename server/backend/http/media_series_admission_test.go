package fbhttp

import (
	"database/sql"
	"encoding/json"
	"fmt"
	"net/http"
	"testing"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
)

func seriesOrderCall(t *testing.T, f *seriesDetailContinueFixture, itemID string, v mediaVariantResponse, extra map[string]any) (int, map[string]json.RawMessage) {
	t.Helper()
	payload := map[string]any{"editionId": v.EditionID, "variantId": v.VariantID, "bindingId": v.BindingID}
	for key, val := range extra {
		payload[key] = val
	}
	r := f.f.call(t, f.actor, http.MethodPost, f.episodeURL(itemID)+"/playback-resolutions", payload)
	var raw map[string]json.RawMessage
	_ = json.Unmarshal(r.Body.Bytes(), &raw)
	return r.Code, raw
}

func mustNotAdmitSeries(t *testing.T, status int, raw map[string]json.RawMessage, wantStatus int, wantCode string) {
	t.Helper()
	var code string
	_ = json.Unmarshal(raw["code"], &code)
	if status != wantStatus || wantCode != "" && code != wantCode || raw["leaseId"] != nil || raw["sessionId"] != nil || raw["endpoint"] != nil {
		t.Fatalf("expected non-admission %d %s; status=%d code=%s exposedLease=%v", wantStatus, wantCode, status, code, raw["leaseId"] != nil)
	}
}

func mustAdmitSeries(t *testing.T, status int, raw map[string]json.RawMessage, wantPosition int64) string {
	t.Helper()
	var prog medialibrary.WatchProgress
	var id string
	if status != http.StatusOK || json.Unmarshal(raw["sessionId"], &id) != nil || id == "" || json.Unmarshal(raw["watchProgress"], &prog) != nil || prog.PositionMs != wantPosition {
		t.Fatalf("expected successful native admission at %d; status=%d position=%d", wantPosition, status, prog.PositionMs)
	}
	return id
}

func freshSeriesOrderCheckpoint(t *testing.T, f *seriesDetailContinueFixture) *catalogSeriesDetailContinue {
	t.Helper()
	d, _ := f.detail(t, f.actor)
	if d.SeriesContinue == nil || d.SeriesContinue.SeriesStructureRevision < 1 {
		t.Fatal("fixture requires latest exact series detail with same-snapshot structure")
	}
	return d.SeriesContinue
}

func TestSeriesAdmissionRejectsStaleQueueAfterActualScanAndRetainsWriter(t *testing.T) {
	f := newSeriesDetailContinueFixture(t, false)
	v := f.versions(t, f.single)[0]
	writer := f.begin(t, f.single, v, "")
	f.report(t, writer, 1, 72_000, false)
	old := freshSeriesOrderCheckpoint(t, f)
	var sources struct{ Items []mediaLibrarySourceSummary }
	seriesDetailRead(t, f.f, f.actor, "/api/media-library/v1/libraries/"+f.library+"/sources", &sources)
	if len(sources.Items) != 1 {
		t.Fatal("fixture binding missing")
	}
	catalogFixtureWrite(t, f.f, "show/Series.S02E04.mkv", "actual scan inserts a new episode")
	scanFixtureLibrary(t, f.f, mediaLibrarySummary{ID: f.library}, sources.Items[0], "series-admission-order-insert")
	rows := f.episodes(t)
	if len(rows) != 4 || rows[3].EpisodeNumber != 4 {
		t.Fatal("scan did not add episode 4")
	}
	after := freshSeriesOrderCheckpoint(t, f)
	if after.OrderRevision != old.OrderRevision || after.OrderID != old.OrderID || after.SeriesStructureRevision <= old.SeriesStructureRevision || after.Revision != old.Revision {
		t.Fatal("must exercise single changed structure version rather than a different file/checkpoint")
	}
	req := map[string]any{"seriesOrder": old.SeriesPlaybackOrder, "watchProgress": true, "continueRevision": old.Revision}
	for i := 0; i < mediaSessionsPerViewer+1; i++ {
		code, raw := seriesOrderCall(t, f, f.single.EpisodeID, v, req)
		mustNotAdmitSeries(t, code, raw, http.StatusConflict, "series_order_changed")
	}
	f.report(t, writer, 2, 75_000, false) // No write owner or lease slot stolen.
	fresh := freshSeriesOrderCheckpoint(t, f)
	code, raw := seriesOrderCall(t, f, f.single.EpisodeID, v, map[string]any{
		"seriesOrder": fresh.SeriesPlaybackOrder, "watchProgress": true, "continueRevision": fresh.Revision,
	})
	admitted := mustAdmitSeries(t, code, raw, 75_000)
	f.report(t, admitted, 1, 77_000, false)
}

func TestSeriesAdmissionChecksPayloadAndIndependentMapping(t *testing.T) {
	f := newSeriesDetailContinueFixture(t, false)
	v := f.versions(t, f.single)[0]
	writer := f.begin(t, f.single, v, "")
	f.report(t, writer, 1, 72_000, false)
	p := freshSeriesOrderCheckpoint(t, f)
	order := p.SeriesPlaybackOrder
	wrongSlot := order
	wrongSlot.SeasonNumber = 1
	wrongNamedSeason := order
	wrongNamedSeason.SeasonID = f.series
	wrongItem := order
	wrongItem.EpisodeID = f.combined.EpisodeID
	wrongNumbers := order
	wrongNumbers.EpisodeNumber = 2
	wrongOrder := order
	wrongOrder.OrderRevision++
	for _, tt := range []struct {
		name  string
		field any
		want  int
		watch bool
		rev   string
	}{
		{"explicit null", nil, 400, true, p.Revision}, {"unknown", map[string]any{"unexpected": 1}, 400, true, p.Revision},
		{"wrong target path", wrongItem, 400, true, p.Revision}, {"missing existing exact revision", order, 400, true, ""},
		{"no progress consent", order, 400, false, p.Revision}, {"different season number", wrongSlot, 409, true, p.Revision},
		{"different season ID", wrongNamedSeason, 409, true, p.Revision}, {"different episode number", wrongNumbers, 409, true, p.Revision},
		{"different order revision", wrongOrder, 409, true, p.Revision},
	} {
		t.Run(tt.name, func(t *testing.T) {
			code, raw := seriesOrderCall(t, f, f.single.EpisodeID, v, map[string]any{
				"seriesOrder": tt.field, "watchProgress": tt.watch, "continueRevision": tt.rev,
			})
			wantCode := ""
			if tt.want == 409 {
				wantCode = "series_order_changed"
			}
			mustNotAdmitSeries(t, code, raw, tt.want, wantCode)
		})
	}
	f.report(t, writer, 2, 73_000, false)
	p = freshSeriesOrderCheckpoint(t, f)
	code, raw := seriesOrderCall(t, f, f.single.EpisodeID, v, map[string]any{
		"seriesOrder": order, "watchProgress": true, "continueRevision": p.Revision, "fromStart": true,
	})
	reset := mustAdmitSeries(t, code, raw, 0)
	f.report(t, reset, 1, 74_000, false)
	p = freshSeriesOrderCheckpoint(t, f)

	// Keep native identity and watch checkpoint untouched while changing only
	// the synthetic file's structure role. Cannot reuse the old single proof.
	if err := f.f.store.WithTx(t.Context(), func(tx *sql.Tx) error {
		_, err := tx.ExecContext(t.Context(), "UPDATE file_item_mapping SET role='part' WHERE library_id=? AND item_id=? AND variant_id=? AND binding_id=? AND active=1", f.library, f.single.EpisodeID, v.VariantID, v.BindingID)
		return err
	}); err != nil {
		t.Fatal(err)
	}
	code, raw = seriesOrderCall(t, f, f.single.EpisodeID, v, map[string]any{
		"seriesOrder": p.SeriesPlaybackOrder, "watchProgress": true, "continueRevision": p.Revision,
	})
	mustNotAdmitSeries(t, code, raw, http.StatusConflict, "series_order_changed")
	f.report(t, reset, 2, 76_000, false)
}

func TestSeriesAdmissionKeepsLegacyPayloadsAndSeparatesCheckpointConflict(t *testing.T) {
	f := newSeriesDetailContinueFixture(t, false)
	v := f.versions(t, f.single)[0]
	writer := f.begin(t, f.single, v, "")
	f.report(t, writer, 1, 72_000, false)
	p := freshSeriesOrderCheckpoint(t, f)
	f.report(t, writer, 2, 75_000, false)
	current := freshSeriesOrderCheckpoint(t, f)

	code, raw := seriesOrderCall(t, f, f.single.EpisodeID, v, map[string]any{
		"seriesOrder": p.SeriesPlaybackOrder, "watchProgress": true, "continueRevision": p.Revision,
	})
	mustNotAdmitSeries(t, code, raw, http.StatusConflict, "watch_checkpoint_changed")
	code, raw = seriesOrderCall(t, f, f.single.EpisodeID, v, nil)
	if code != http.StatusOK || raw["watchProgress"] != nil {
		t.Fatalf("legacy plain playback changed: %d", code)
	}
	code, raw = seriesOrderCall(t, f, f.single.EpisodeID, v, map[string]any{"watchProgress": true, "continueRevision": current.Revision})
	legacy := mustAdmitSeries(t, code, raw, 75_000)
	f.report(t, legacy, 1, 76_000, false)
	code, raw = seriesOrderCall(t, f, f.single.EpisodeID, v, map[string]any{"watchProgress": true, "fromStart": true})
	legacy = mustAdmitSeries(t, code, raw, 0)
	f.report(t, legacy, 1, 71_000, false)
}

func TestSeriesAdmissionAdditionalConstraintDoesNotGrantSharedOwnerScope(t *testing.T) {
	f := newSeriesDetailContinueFixture(t, false)
	v := f.versions(t, f.single)[0]
	f.report(t, f.begin(t, f.single, v, ""), 1, 72_000, false)
	owner := freshSeriesOrderCheckpoint(t, f)
	lib, err := f.f.store.GetLibrary(t.Context(), f.actor, f.library)
	if err != nil {
		t.Fatal(err)
	}
	r := f.f.call(t, f.actor, http.MethodPut, fmt.Sprintf("/api/media-library/v1/libraries/%s/members/%d", f.library, f.f.viewer.ID),
		map[string]any{"operationId": "series-admission-share", "expectedRevision": lib.Revision, "role": "viewer"})
	if r.Code != http.StatusOK {
		t.Fatalf("fixture share: %d", r.Code)
	}
	viewer := *f
	viewer.actor = f.f.viewer.ID
	active := viewer.begin(t, viewer.single, v, "")
	viewer.report(t, active, 1, 34_000, false)
	viewer.forbid(t, viewer.actor, "in_progress")
	candidates, err := viewer.f.store.ListRecentItemWatchCandidates(t.Context(), viewer.actor, viewer.library, viewer.single.EpisodeID, 2)
	if err != nil || len(candidates) != 1 {
		t.Fatalf("fixture viewer checkpoint: %d %v", len(candidates), err)
	}
	status, raw := seriesOrderCall(t, &viewer, viewer.single.EpisodeID, v, map[string]any{
		"seriesOrder": owner.SeriesPlaybackOrder, "watchProgress": true, "continueRevision": candidates[0].Revision(),
	})
	mustNotAdmitSeries(t, status, raw, http.StatusConflict, "series_order_changed")
	viewer.report(t, active, 2, 39_000, false)
	candidates, err = viewer.f.store.ListRecentItemWatchCandidates(t.Context(), viewer.actor, viewer.library, viewer.single.EpisodeID, 2)
	if err != nil || len(candidates) != 1 {
		t.Fatalf("updated viewer checkpoint: %d %v", len(candidates), err)
	}
	status, raw = seriesOrderCall(t, &viewer, viewer.single.EpisodeID, v, map[string]any{"watchProgress": true, "continueRevision": candidates[0].Revision()})
	mustAdmitSeries(t, status, raw, 39_000) // Existing shared-player contract still works.
	if own := freshSeriesOrderCheckpoint(t, f); own.PositionMs != 72_000 {
		t.Fatal("another user changed this owner's checkpoint")
	}
}
