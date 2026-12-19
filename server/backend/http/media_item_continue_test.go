package fbhttp

import (
	"database/sql"
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"testing"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
)

func movieDetailContinueRead(t *testing.T, f *mediaAccessFixture, actor uint) (*mediaItemDetail, map[string]json.RawMessage) {
	t.Helper()
	res := f.f.call(t, actor, http.MethodGet, f.base, nil)
	var result mediaItemDetail
	var fields map[string]json.RawMessage
	if res.Code != http.StatusOK || json.Unmarshal(res.Body.Bytes(), &result) != nil || json.Unmarshal(res.Body.Bytes(), &fields) != nil || result.Card == nil {
		t.Fatalf("movie detail: status=%d, hasCard=%v", res.Code, result.Card != nil)
	}
	return &result, fields
}

func movieDetailOpen(t *testing.T, f *mediaAccessFixture, actor uint, rev string) (string, medialibrary.WatchProgress) {
	t.Helper()
	req := map[string]any{"editionId": f.variant.EditionID, "variantId": f.variant.VariantID, "bindingId": f.variant.BindingID, "watchProgress": true}
	if rev != "" {
		req["continueRevision"] = rev
	}
	res := f.f.call(t, actor, http.MethodPost, f.base+"/playback-resolutions", req)
	var admission struct {
		SessionID     string
		WatchProgress *medialibrary.WatchProgress
	}
	if res.Code != http.StatusOK || json.Unmarshal(res.Body.Bytes(), &admission) != nil || admission.SessionID == "" || admission.WatchProgress == nil {
		t.Fatalf("synthetic movie lease: status=%d", res.Code)
	}
	return admission.SessionID, *admission.WatchProgress
}

func movieDetailReport(t *testing.T, f *mediaAccessFixture, actor uint, session string, seq, pos int64, ended bool) {
	t.Helper()
	duration := int64(120_000)
	if res := f.f.call(t, actor, http.MethodPost, "/api/media-library/v1/playback-sessions/"+session+"/progress", medialibrary.WatchEvent{
		Sequence: seq, PositionMs: pos, DurationMs: &duration, Ended: ended,
	}); res.Code != http.StatusOK {
		t.Fatalf("movie progress session no longer owns its position: status=%d", res.Code)
	}
}

func requireNoMovieDetailContinue(t *testing.T, f *mediaAccessFixture, actor uint, expectedState string) {
	t.Helper()
	detail, raw := movieDetailContinueRead(t, f, actor)
	if detail.Continue != nil || raw["continue"] != nil || detail.Card.EffectiveWatchState != expectedState {
		t.Fatalf("detail unexpectedly changed for absent proof: watch=%s hasField=%v", detail.Card.EffectiveWatchState, raw["continue"] != nil)
	}
}

func TestMovieDetailContinueUsesOnlyTheOwnedAndCurrentExactTimeline(t *testing.T) {
	f := newMediaAccessFixture(t)
	actor := f.f.owner.ID
	requireNoMovieDetailContinue(t, f, actor, "unwatched")

	// Shared viewers retain their existing readable detail/continue row and
	// playback grants, but the new response field is not broadening scope.
	shared, _ := movieDetailOpen(t, f, f.f.viewer.ID, "")
	movieDetailReport(t, f, f.f.viewer.ID, shared, 1, 31_000, false)
	requireNoMovieDetailContinue(t, f, f.f.viewer.ID, "in_progress")
	requireNoMovieDetailContinue(t, f, actor, "unwatched")

	stream, _ := movieDetailOpen(t, f, actor, "")
	movieDetailReport(t, f, actor, stream, 1, 72_000, false)
	res, raw := movieDetailContinueRead(t, f, actor)
	p := res.Continue
	if p == nil {
		t.Fatal("exact owner checkpoint absent from normal detail")
	}
	if p.PositionMs != 72_000 || p.DurationMs == nil || *p.DurationMs != 120_000 || len(p.Revision) != 43 ||
		p.Variant.ItemID != f.item.ID || p.Variant.VariantID != f.variant.VariantID || p.Variant.EditionID != f.variant.EditionID ||
		p.Variant.BindingID != f.variant.BindingID || p.Variant.SourceFileID != f.variant.SourceFileID ||
		p.Variant.FileRevision != f.variant.FileRevision || p.Variant.IdentityEpoch != f.variant.IdentityEpoch ||
		p.Variant.WeakIdentity || p.Variant.Availability != "available" || p.Variant.DisplayName != res.Card.Title {
		t.Fatalf("exact owner checkpoint mismatch: %+v", p)
	}
	var projection map[string]json.RawMessage
	if err := json.Unmarshal(raw["continue"], &projection); err != nil || len(projection) != 4 {
		t.Fatalf("watch projection must expose only approved fields: %v", err)
	}
	var projectedVariant map[string]json.RawMessage
	if err := json.Unmarshal(projection["variant"], &projectedVariant); err != nil || len(projectedVariant) != 11 {
		t.Fatalf("watch projection variant shape: %v, %d keys", err, len(projectedVariant))
	}
	for _, key := range []string{"itemId", "editionId", "variantId", "bindingId", "sourceFileId", "displayName", "fileRevision", "identityEpoch", "mappingRevision", "weakIdentity", "availability"} {
		if _, ok := projectedVariant[key]; !ok {
			t.Fatalf("missing allowed field %q", key)
		}
	}
	// The read did not resolve a lease or take ownership. Existing stream
	// can still publish and makes the old public checkpoint stale.
	movieDetailReport(t, f, actor, stream, 2, 73_000, false)
	newer, _ := movieDetailContinueRead(t, f, actor)
	if newer.Continue == nil || newer.Continue.Revision == p.Revision || newer.Continue.PositionMs != 73_000 {
		t.Fatal("normal detail reused a superseded checkpoint")
	}
	reopen, begin := movieDetailOpen(t, f, actor, newer.Continue.Revision)
	if begin.PositionMs != 73_000 {
		t.Fatalf("confirmed detail cannot reopen its exact continuation: %+v", begin)
	}
	movieDetailReport(t, f, actor, reopen, 1, 120_000, true)
	requireNoMovieDetailContinue(t, f, actor, "watched")
}

func TestMovieDetailContinueOmitsHiddenAndReplacedCheckpoints(t *testing.T) {
	f := newMediaAccessFixture(t)
	actor := f.f.owner.ID
	stream, _ := movieDetailOpen(t, f, actor, "")
	movieDetailReport(t, f, actor, stream, 1, 72_000, false)
	before, _ := movieDetailContinueRead(t, f, actor)
	if before.Continue == nil {
		t.Fatal("fixture must have a known exact checkpoint before hiding")
	}
	removed := f.f.call(t, actor, http.MethodPost, f.base+"/remove-continue", map[string]any{
		"editionId": f.variant.EditionID, "variantId": f.variant.VariantID, "bindingId": f.variant.BindingID,
		"expectedRevision": before.Continue.Revision,
	})
	if removed.Code != http.StatusNoContent {
		t.Fatalf("hide fixture checkpoint: status=%d", removed.Code)
	}
	// Existing effective watch classification intentionally remains, while
	// hidden is explicitly not a valid continuation.
	requireNoMovieDetailContinue(t, f, actor, "in_progress")

	reopen, _ := movieDetailOpen(t, f, actor, "")
	movieDetailReport(t, f, actor, reopen, 1, 60_000, false)
	for _, id := range []string{stream, reopen} {
		_ = f.f.call(t, actor, http.MethodDelete, "/api/media-library/v1/playback-sessions/"+id, nil)
	}
	media := filepath.Join(f.f.root, "films", "film.mp4")
	if err := os.Remove(media); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(media, []byte("a different synthetic file"), 0o600); err != nil {
		t.Fatal(err)
	}
	now := f.f.call(t, actor, http.MethodGet, f.base, nil)
	if now.Code != http.StatusNotFound && now.Code != http.StatusOK {
		t.Fatalf("unexpected replacement status %d", now.Code)
	}
	var fields map[string]json.RawMessage
	if err := json.Unmarshal(now.Body.Bytes(), &fields); err == nil && fields["continue"] != nil {
		t.Fatalf("replacement response contained a checkpoint: status=%d", now.Code)
	}
}

func TestMovieDetailContinueRefusesChangedSnapshotAndMultipleProofs(t *testing.T) {
	f := newMediaAccessFixture(t)
	actor := f.f.owner.ID
	session, _ := movieDetailOpen(t, f, actor, "")
	movieDetailReport(t, f, actor, session, 1, 72_000, false)
	ctx := t.Context()
	owner, err := f.f.h.storage.Users.Get(f.f.h.server.Root, actor)
	if err != nil {
		t.Fatal(err)
	}
	settings, err := f.f.h.storage.Settings.Get()
	if err != nil {
		t.Fatal(err)
	}
	d := &data{store: f.f.h.storage, server: f.f.h.server, settings: settings, user: owner, authCheck: func() error { return nil }}
	lib, err := currentMediaLibrary(ctx, d, actor, f.item.LibraryID)
	if err != nil {
		t.Fatal(err)
	}
	makeProof := func() (*catalogView, *catalogCard) {
		t.Helper()
		view := newCatalogView(d)
		card := &catalogCard{Ref: catalogRef{LibraryID: lib.ID, ItemID: f.item.ID},
			StructureKind: "movie", Availability: "available", CanActions: map[string]bool{"play": true}}
		if err := view.projectEffectiveWatchState(ctx, lib, medialibrary.BrowseCandidate{ID: f.item.ID, Kind: "movie"}, card); err != nil {
			t.Fatal(err)
		}
		if err := view.revalidateSources(ctx); err != nil {
			t.Fatal(err)
		}
		return view, card
	}
	old, card := makeProof()
	movieDetailReport(t, f, actor, session, 2, 65_000, false)
	if old.verifiedDetailContinue(ctx, lib, card) != nil {
		t.Fatal("late projection accepted a seek made after validation")
	}

	// Duplicate the existing proof into a second otherwise eligible exact
	// edition for the same item; this writes only the synthetic fixture DB.
	if err := f.f.store.WithTx(ctx, func(tx *sql.Tx) error {
		for _, query := range []string{
			`INSERT INTO edition(id, library_id, item_id, name) SELECT 'dot-second-edition',library_id,item_id,'Other edition' FROM user_watch_progress WHERE user_id=? AND library_id=? AND item_id=?`,
			`INSERT INTO variant(id,library_id,edition_id,source_file_id) SELECT 'dot-second-variant',library_id,'dot-second-edition',source_file_id FROM user_watch_progress WHERE user_id=? AND library_id=? AND item_id=?`,
			`INSERT INTO user_watch_progress(user_id,library_id,item_id,source_file_id,edition_id,variant_id,file_revision,identity_epoch,edition_revision,mapping_revision,native_stamp,session_id,reset_revision,series_watch_reset_revision,sequence,position_ms,duration_ms,completed,updated_at) SELECT user_id,library_id,item_id,source_file_id,'dot-second-edition','dot-second-variant',file_revision,identity_epoch,1,1,native_stamp,'synthetic-other-session',reset_revision,series_watch_reset_revision,1,30000,duration_ms,completed,updated_at FROM user_watch_progress WHERE user_id=? AND library_id=? AND item_id=?`,
		} {
			if _, err := tx.ExecContext(ctx, query, actor, lib.ID, f.item.ID); err != nil {
				return err
			}
		}
		return nil
	}); err != nil {
		t.Fatal(err)
	}
	requireNoMovieDetailContinue(t, f, actor, "in_progress")
}
