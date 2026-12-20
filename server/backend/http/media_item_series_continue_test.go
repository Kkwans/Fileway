package fbhttp

import (
	"database/sql"
	"encoding/json"
	"fmt"
	"net/http"
	"net/url"
	"testing"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
)

type seriesDetailContinueFixture struct {
	f        *mediaScanHTTPFixture
	actor    uint
	library  string
	series   string
	base     string
	season   catalogSeason
	single   catalogEpisode
	combined catalogEpisode
}

func newSeriesDetailContinueFixture(t *testing.T, twoVersions bool) *seriesDetailContinueFixture {
	t.Helper()
	f := newMediaScanHTTPFixture(t)
	for name, content := range map[string]string{
		"show/tvshow.nfo":           `<tvshow><title>Series</title></tvshow>`,
		"show/Series.S01E01.mkv":    "other season same episode number",
		"show/Series.S02E01.mkv":    "second season standalone",
		"show/Series.S02E02E03.mkv": "combined file for two episodes",
	} {
		catalogFixtureWrite(t, f, name, content)
	}
	if twoVersions {
		catalogFixtureWrite(t, f, "show/Series.S02E01.720p.mkv", "other version")
	}
	library, source := f.libraryAndSource(t)
	scanFixtureLibrary(t, f, library, source, "series-detail-continue-scan")
	catalog, err := f.store.ListCatalogItems(t.Context(), f.owner.ID, library.ID, medialibrary.CatalogListOptions{Kind: "series"})
	if err != nil || len(catalog.Items) != 1 {
		t.Fatalf("series fixture: %v", err)
	}
	actor, series := f.owner.ID, catalog.Items[0].ID
	base := fmt.Sprintf("/api/media-library/v1/libraries/%s/items/%s", library.ID, series)
	var seasons catalogStructurePage[catalogSeason]
	seriesDetailRead(t, f, actor, base+"/seasons", &seasons)
	if len(seasons.Items) != 2 || seasons.Items[1].Number != 2 {
		t.Fatal("expected two seasons with the same S/E labels across seasons")
	}
	season := seasons.Items[1]
	out := &seriesDetailContinueFixture{f: f, actor: actor, library: library.ID, series: series, base: base, season: season}
	episodes := out.episodes(t)
	if len(episodes) != 3 || episodes[0].EpisodeNumber != 1 || episodes[1].EpisodeNumber != 2 || episodes[2].EpisodeNumber != 3 ||
		episodes[0].Playback == nil || !episodes[0].Playback.IndependentStart ||
		episodes[1].Playback == nil || episodes[1].Playback.IndependentStart {
		t.Fatal("incorrect independent vs combined fixture")
	}
	out.single, out.combined = episodes[0], episodes[1]
	return out
}

func seriesDetailRead(t *testing.T, f *mediaScanHTTPFixture, actor uint, path string, result any) []byte {
	t.Helper()
	res := f.call(t, actor, http.MethodGet, path, nil)
	if res.Code != http.StatusOK || json.Unmarshal(res.Body.Bytes(), result) != nil {
		t.Fatalf("fixture GET status=%d response=%s", res.Code, res.Body)
	}
	return res.Body.Bytes()
}

func (f *seriesDetailContinueFixture) episodes(t *testing.T) []catalogEpisode {
	t.Helper()
	var result catalogStructurePage[catalogEpisode]
	path := f.base + "/episodes?seasonId=" + url.QueryEscape(f.season.SeasonID) + "&orderId=" + url.QueryEscape(f.season.OrderID)
	seriesDetailRead(t, f.f, f.actor, path, &result)
	return result.Items
}

func (f *seriesDetailContinueFixture) episodeURL(id string) string {
	return fmt.Sprintf("/api/media-library/v1/libraries/%s/items/%s", f.library, id)
}

func (f *seriesDetailContinueFixture) versions(t *testing.T, episode catalogEpisode) []mediaVariantResponse {
	t.Helper()
	var result struct{ Items []mediaVariantResponse }
	seriesDetailRead(t, f.f, f.actor, f.episodeURL(episode.EpisodeID)+"/variants", &result)
	if len(result.Items) < 1 {
		t.Fatal("fixture needs a version")
	}
	return result.Items
}

func (f *seriesDetailContinueFixture) begin(t *testing.T, episode catalogEpisode, v mediaVariantResponse, revision string) string {
	t.Helper()
	body := map[string]any{"editionId": v.EditionID, "variantId": v.VariantID, "bindingId": v.BindingID, "watchProgress": true}
	if revision != "" {
		body["continueRevision"] = revision
	}
	res := f.f.call(t, f.actor, http.MethodPost, f.episodeURL(episode.EpisodeID)+"/playback-resolutions", body)
	var session testMediaResolution
	if res.Code != http.StatusOK || json.Unmarshal(res.Body.Bytes(), &session) != nil || session.SessionID == "" {
		t.Fatalf("fixture resolution status=%d response=%s", res.Code, res.Body)
	}
	return session.SessionID
}

func (f *seriesDetailContinueFixture) report(t *testing.T, session string, sequence, position int64, ended bool) {
	t.Helper()
	duration := int64(120_000)
	res := f.f.call(t, f.actor, http.MethodPost, "/api/media-library/v1/playback-sessions/"+session+"/progress",
		medialibrary.WatchEvent{Sequence: sequence, PositionMs: position, DurationMs: &duration, Ended: ended})
	if res.Code != http.StatusOK {
		t.Fatalf("fixture progress status=%d response=%s", res.Code, res.Body)
	}
}

func (f *seriesDetailContinueFixture) detail(t *testing.T, actor uint) (mediaItemDetail, map[string]json.RawMessage) {
	t.Helper()
	var result mediaItemDetail
	raw := seriesDetailRead(t, f.f, actor, f.base, &result)
	var fields map[string]json.RawMessage
	if result.Card == nil || result.Card.StructureKind != "series" || result.Card.Ref.ItemID != f.series ||
		json.Unmarshal(raw, &fields) != nil || fields["continue"] != nil {
		t.Fatal("series detail must keep ordinary card and distinct optional continuation")
	}
	return result, fields
}

func (f *seriesDetailContinueFixture) forbid(t *testing.T, actor uint, state string) {
	t.Helper()
	detail, raw := f.detail(t, actor)
	if detail.Card.EffectiveWatchState != state || detail.SeriesContinue != nil || raw["seriesContinue"] != nil {
		t.Fatalf("state=%s, expected=%s, has seriesContinue=%v", detail.Card.EffectiveWatchState, state, detail.SeriesContinue != nil)
	}
}

func TestSeriesDetailContinueUsesOnlyExactIndependentOwnedEpisode(t *testing.T) {
	f := newSeriesDetailContinueFixture(t, false)
	f.forbid(t, f.actor, "unwatched")

	variant := f.versions(t, f.single)[0]
	active := f.begin(t, f.single, variant, "")
	f.report(t, active, 1, 72_000, false)
	detail, fields := f.detail(t, f.actor)
	p := detail.SeriesContinue
	if p == nil || detail.Card.EffectiveWatchState != "in_progress" || p.SeriesID != f.series ||
		p.SeasonID != f.season.SeasonID || p.EpisodeID != f.single.EpisodeID || p.OrderID != f.season.OrderID ||
		p.OrderRevision <= 0 || p.SeasonNumber != 2 || p.EpisodeNumber != 1 ||
		p.Variant.ItemID != f.single.EpisodeID || p.Variant.VariantID != variant.VariantID || p.Variant.EditionID != variant.EditionID ||
		p.Variant.BindingID != variant.BindingID || p.Variant.SourceFileID != variant.SourceFileID ||
		p.Variant.FileRevision != variant.FileRevision || p.Variant.IdentityEpoch != variant.IdentityEpoch ||
		p.Variant.DisplayName == "" || p.Variant.Availability != "available" || p.Variant.WeakIdentity ||
		len(p.Revision) != 43 || p.PositionMs != 72_000 || p.DurationMs == nil || *p.DurationMs != 120_000 {
		t.Fatalf("response is missing the verified series/season/episode timeline: %+v", p)
	}
	var keys map[string]json.RawMessage
	if json.Unmarshal(fields["seriesContinue"], &keys) != nil || len(keys) != 12 {
		t.Fatal("nonpublic playback fields must stay out of the series response")
	}
	var variantFields map[string]json.RawMessage
	if json.Unmarshal(keys["variant"], &variantFields) != nil || len(variantFields) != 11 {
		t.Fatal("nonpublic source fields must stay out of the series response")
	}
	rows := f.episodes(t)
	if rows[0].Progress == nil || *rows[0].Progress != 0.6 || rows[0].ProgressUpdatedAt == nil {
		t.Fatal("ordinary per-episode progress changed")
	}

	f.report(t, active, 2, 73_000, false) // GET didn't take the writer.
	detail, _ = f.detail(t, f.actor)
	if newer := detail.SeriesContinue; newer == nil || newer.Revision == p.Revision || newer.PositionMs != 73_000 {
		t.Fatal("GET returned a superseded checkpoint")
	}
	reopened := f.begin(t, f.single, variant, detail.SeriesContinue.Revision)
	f.report(t, reopened, 1, 120_000, true)
	f.forbid(t, f.actor, "in_progress") // others in the series remain unwatched.
}

func TestSeriesDetailContinueOmitsSharedHiddenAndCombinedCheckpoints(t *testing.T) {
	f := newSeriesDetailContinueFixture(t, false)
	lib, err := f.f.store.GetLibrary(t.Context(), f.actor, f.library)
	if err != nil {
		t.Fatal(err)
	}
	access := f.f.call(t, f.actor, http.MethodPut, fmt.Sprintf("/api/media-library/v1/libraries/%s/members/%d", f.library, f.f.viewer.ID),
		map[string]any{"operationId": "series-detail-continue-share", "expectedRevision": lib.Revision, "role": "viewer"})
	if access.Code != http.StatusOK {
		t.Fatalf("fixture share status=%d response=%s", access.Code, access.Body)
	}
	variant := f.versions(t, f.single)[0]
	f.report(t, f.begin(t, f.single, variant, ""), 1, 72_000, false)
	f.forbid(t, f.f.viewer.ID, "unwatched")
	shared := *f
	shared.actor = f.f.viewer.ID
	shared.report(t, shared.begin(t, f.single, variant, ""), 1, 32_000, false)
	f.forbid(t, shared.actor, "in_progress") // own checkpoint but shared library.
	detail, _ := f.detail(t, f.actor)
	if detail.SeriesContinue == nil || detail.SeriesContinue.PositionMs != 72_000 {
		t.Fatal("shared progress affected the owner's series continuation")
	}
	p := detail.SeriesContinue
	res := f.f.call(t, f.actor, http.MethodPost, f.episodeURL(f.single.EpisodeID)+"/remove-continue",
		map[string]any{"editionId": variant.EditionID, "variantId": variant.VariantID, "bindingId": variant.BindingID, "expectedRevision": p.Revision})
	if res.Code != http.StatusNoContent {
		t.Fatalf("fixture hide status=%d", res.Code)
	}
	f.forbid(t, f.actor, "in_progress")
	combined := f.versions(t, f.combined)[0]
	f.report(t, f.begin(t, f.combined, combined, ""), 1, 42_000, false)
	f.forbid(t, f.actor, "in_progress")
	rows := f.episodes(t)
	if rows[1].Progress != nil || rows[2].Progress != nil {
		t.Fatal("combined playback cannot establish a standalone episode percentage")
	}
}

func TestSeriesDetailContinueRefusesMultipleCandidates(t *testing.T) {
	f := newSeriesDetailContinueFixture(t, true)
	versions := f.versions(t, f.single)
	if len(versions) != 2 {
		t.Fatal("fixture must provide two valid versions")
	}
	f.report(t, f.begin(t, f.single, versions[0], ""), 1, 72_000, false)
	f.report(t, f.begin(t, f.single, versions[1], ""), 1, 71_000, false)
	f.forbid(t, f.actor, "in_progress")
}

func TestSeriesDetailContinueRechecksMappingWithoutProjectingChangedSource(t *testing.T) {
	f := newSeriesDetailContinueFixture(t, false)
	v := f.versions(t, f.single)[0]
	f.report(t, f.begin(t, f.single, v, ""), 1, 72_000, false)
	detail, _ := f.detail(t, f.actor)
	if detail.SeriesContinue == nil {
		t.Fatal("fixture checkpoint missing before remapping")
	}
	if err := f.f.store.WithTx(t.Context(), func(tx *sql.Tx) error {
		result, err := tx.ExecContext(t.Context(), "UPDATE file_item_mapping SET role='part' WHERE library_id=? AND item_id=? AND variant_id=? AND binding_id=? AND active=1", f.library, f.single.EpisodeID, v.VariantID, v.BindingID)
		if err != nil {
			return err
		}
		rows, err := result.RowsAffected()
		if err != nil {
			return err
		}
		if rows != 1 {
			return fmt.Errorf("expected one matching synthetic mapping, got %d", rows)
		}
		return nil
	}); err != nil {
		t.Fatal(err)
	}
	f.forbid(t, f.actor, "in_progress")
	if got := f.episodes(t)[0].Progress; got != nil {
		t.Fatal("changed mapping cannot supply independent percent")
	}
}

func TestSeriesDetailContinueRequiresConsistentCurrentSeasonAndOrder(t *testing.T) {
	f := newSeriesDetailContinueFixture(t, false)
	v := f.versions(t, f.single)[0]
	active := f.begin(t, f.single, v, "")
	f.report(t, active, 1, 72_000, false)
	detail, _ := f.detail(t, f.actor)
	p := detail.SeriesContinue
	if p == nil {
		t.Fatal("fixture needs initial ordered proof")
	}
	var seasons catalogStructurePage[catalogSeason]
	seriesDetailRead(t, f.f, f.actor, f.base+"/seasons", &seasons)
	otherSeason := seasons.Items[0].SeasonID
	mutate := func(query string, values ...any) {
		t.Helper()
		if err := f.f.store.WithTx(t.Context(), func(tx *sql.Tx) error {
			_, err := tx.ExecContext(t.Context(), query, values...)
			return err
		}); err != nil {
			t.Fatal(err)
		}
	}
	// Keep local order/parent joins intact, but make the underlying catalog
	// scope inconsistent. The ordinary series aggregate is unchanged.
	mutate("UPDATE item_structure SET season_id=NULL WHERE library_id=? AND item_id=?", f.library, f.single.EpisodeID)
	f.forbid(t, f.actor, "in_progress")
	mutate("UPDATE item_structure SET season_id=? WHERE library_id=? AND item_id=?", otherSeason, f.library, f.single.EpisodeID)
	f.forbid(t, f.actor, "in_progress")
	mutate("UPDATE item_structure SET season_id=? WHERE library_id=? AND item_id=?", f.season.SeasonID, f.library, f.single.EpisodeID)
	mutate("UPDATE episode_order SET revision=revision+1 WHERE library_id=? AND id=?", f.library, p.OrderID)
	f.report(t, active, 2, 75_000, false)
	current, _ := f.detail(t, f.actor)
	if q := current.SeriesContinue; q == nil || q.OrderRevision != p.OrderRevision+1 || q.OrderID != p.OrderID || q.PositionMs != 75_000 {
		t.Fatal("series continuation must carry the order revision from this read")
	}
}
