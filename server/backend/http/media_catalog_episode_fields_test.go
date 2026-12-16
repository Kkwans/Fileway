package fbhttp

import (
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"testing"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/rules"
)

func TestCatalogEpisodeOverviewAndWatchProgress(t *testing.T) {
	f := newMediaScanHTTPFixture(t)
	for name, content := range map[string]string{
		"show/tvshow.nfo":             `<tvshow><title>Series</title></tvshow>`,
		"show/Series.S01E01.mkv":      "first version",
		"show/Series.S01E01.720p.mkv": "second version",
		"show/Series.S01E01.nfo":      `<episodedetails><title>Episode</title><season>1</season><episode>1</episode><plot>Authorized episode plot</plot></episodedetails>`,
		"show/Series.S01E02E03.mkv":   "combined",
		"show/Series.S01E04.mkv":      "unknown duration",
	} {
		catalogFixtureWrite(t, f, name, content)
	}
	library, source := f.libraryAndSource(t)
	scanFixtureLibrary(t, f, library, source, "episode-fields-scan")
	grant := f.call(t, f.owner.ID, http.MethodPut, fmt.Sprintf("/api/media-library/v1/libraries/%s/members/%d", library.ID, f.viewer.ID), map[string]any{
		"operationId": "episode-fields-share", "expectedRevision": source.LibraryRevision, "role": "viewer",
	})
	if grant.Code != http.StatusOK {
		t.Fatalf("share: %d %s", grant.Code, grant.Body)
	}
	series, err := f.store.ListCatalogItems(t.Context(), f.owner.ID, library.ID, medialibrary.CatalogListOptions{Kind: "series"})
	if err != nil || len(series.Items) != 1 {
		t.Fatalf("series: %+v %v", series, err)
	}
	base := fmt.Sprintf("/api/media-library/v1/libraries/%s/items/%s", library.ID, series.Items[0].ID)
	seasonsResponse := f.call(t, f.viewer.ID, http.MethodGet, base+"/seasons", nil)
	var seasons catalogStructurePage[catalogSeason]
	if seasonsResponse.Code != http.StatusOK || json.Unmarshal(seasonsResponse.Body.Bytes(), &seasons) != nil || len(seasons.Items) != 1 {
		t.Fatalf("seasons: %d %s", seasonsResponse.Code, seasonsResponse.Body)
	}
	path := base + "/episodes?seasonId=" + url.QueryEscape(seasons.Items[0].SeasonID)
	read := func(actor uint) []catalogEpisode {
		t.Helper()
		response := f.call(t, actor, http.MethodGet, path, nil)
		var page catalogStructurePage[catalogEpisode]
		if response.Code != http.StatusOK || json.Unmarshal(response.Body.Bytes(), &page) != nil || len(page.Items) != 4 {
			t.Fatalf("episodes: %d %s", response.Code, response.Body)
		}
		return page.Items
	}
	episodes := read(f.viewer.ID)
	if episodes[0].Overview == nil || *episodes[0].Overview != "Authorized episode plot" || episodes[0].Progress != nil || episodes[0].ProgressUpdatedAt != nil {
		t.Fatalf("initial episode fields: %+v", episodes[0])
	}
	variants := func(episode catalogEpisode) []mediaVariantResponse {
		t.Helper()
		endpoint := fmt.Sprintf("/api/media-library/v1/libraries/%s/items/%s/variants", library.ID, episode.EpisodeID)
		response := f.call(t, f.viewer.ID, http.MethodGet, endpoint, nil)
		var page struct {
			Items []mediaVariantResponse `json:"items"`
		}
		if response.Code != http.StatusOK || json.Unmarshal(response.Body.Bytes(), &page) != nil || len(page.Items) == 0 {
			t.Fatalf("variants: %d %s", response.Code, response.Body)
		}
		return page.Items
	}
	record := func(episode catalogEpisode, variant mediaVariantResponse, event medialibrary.WatchEvent) {
		t.Helper()
		endpoint := fmt.Sprintf("/api/media-library/v1/libraries/%s/items/%s/playback-resolutions", library.ID, episode.EpisodeID)
		response := f.call(t, f.viewer.ID, http.MethodPost, endpoint, map[string]any{
			"editionId": variant.EditionID, "variantId": variant.VariantID, "bindingId": variant.BindingID, "watchProgress": true,
		})
		var session testMediaResolution
		if response.Code != http.StatusOK || json.Unmarshal(response.Body.Bytes(), &session) != nil || session.SessionID == "" {
			t.Fatalf("resolve playback: %d %s", response.Code, response.Body)
		}
		response = f.call(t, f.viewer.ID, http.MethodPost, "/api/media-library/v1/playback-sessions/"+session.SessionID+"/progress", event)
		if response.Code != http.StatusOK {
			t.Fatalf("record progress: %d %s", response.Code, response.Body)
		}
	}
	versions := variants(episodes[0])
	if len(versions) != 2 {
		t.Fatalf("expected two independent versions, got %d", len(versions))
	}
	duration := int64(100_000)
	record(episodes[0], versions[0], medialibrary.WatchEvent{Sequence: 1, PositionMs: 25_000, DurationMs: &duration})
	// A background write unrelated to this episode must not invalidate a
	// fresh page. The same write still fences a continuation, and a newer
	// checkpoint on a different edition must invalidate either projection.
	initialRevision, err := f.store.CatalogReadRevision(t.Context())
	if err != nil {
		t.Fatal(err)
	}
	candidates, err := f.store.ListRecentItemWatchCandidates(t.Context(), f.viewer.ID, library.ID, episodes[0].EpisodeID, 20)
	if err != nil || len(candidates) != 1 {
		t.Fatalf("initial candidates: %d %v", len(candidates), err)
	}
	view := newCatalogView(&data{store: f.h.storage, user: f.viewer})
	view.queryRevision = &initialRevision
	check := func(continuation bool) error {
		return view.verifyEpisodeReads(t.Context(), library.ID, series.Items[0].ID, catalogCursor{}, nil,
			[]episodeWatchRead{{itemID: episodes[0].EpisodeID, limit: 20, candidates: candidates}}, continuation)
	}
	favorite := true
	if _, err := f.store.SetUserState(t.Context(), f.owner.ID, library.ID, episodes[1].EpisodeID, 0, "unrelated-change", medialibrary.UserStatePatch{Favorite: &favorite}); err != nil {
		t.Fatal(err)
	}
	if err := check(true); !errors.Is(err, errCatalogCursorStale) {
		t.Fatalf("stale continuation accepted: %v", err)
	}
	if err := check(false); err != nil {
		t.Fatalf("fresh page rejected for unrelated write: %v", err)
	}
	record(episodes[0], versions[1], medialibrary.WatchEvent{Sequence: 1, PositionMs: 70_000, DurationMs: &duration})
	if err := check(false); !errors.Is(err, errCatalogCursorStale) {
		t.Fatalf("new edition checkpoint ignored: %v", err)
	}
	// Control only the fixture's timestamps so the expected newest version is deterministic.
	if err = f.store.WithTx(t.Context(), func(tx *sql.Tx) error {
		_, err := tx.ExecContext(t.Context(), `UPDATE user_watch_progress SET updated_at=CASE WHEN variant_id=? THEN 10 ELSE 20 END WHERE user_id=? AND library_id=? AND item_id=?`, versions[0].VariantID, f.viewer.ID, library.ID, episodes[0].EpisodeID)
		return err
	}); err != nil {
		t.Fatal(err)
	}
	record(episodes[1], variants(episodes[1])[0], medialibrary.WatchEvent{Sequence: 1, PositionMs: 50_000, DurationMs: &duration})
	record(episodes[3], variants(episodes[3])[0], medialibrary.WatchEvent{Sequence: 1, PositionMs: 20_000})
	viewer := read(f.viewer.ID)
	if viewer[0].Progress == nil || *viewer[0].Progress != 0.7 || viewer[0].ProgressUpdatedAt == nil || *viewer[0].ProgressUpdatedAt != 20 {
		t.Fatalf("newest version's progress and timestamp: %+v", viewer[0])
	}
	if viewer[1].Progress != nil || viewer[1].ProgressUpdatedAt != nil || viewer[2].Progress != nil || viewer[2].ProgressUpdatedAt != nil || viewer[3].Progress != nil || viewer[3].ProgressUpdatedAt != nil {
		t.Fatalf("independent, combined or unknown-duration progress: %+v", viewer)
	}
	if ownerEpisode := read(f.owner.ID)[0]; ownerEpisode.Progress != nil || ownerEpisode.ProgressUpdatedAt != nil {
		t.Fatal("watch progress crossed accounts")
	}
	resetPath := fmt.Sprintf("/api/media-library/v1/libraries/%s/items/%s/user-state", library.ID, episodes[0].EpisodeID)
	reset := f.call(t, f.viewer.ID, http.MethodPatch, resetPath, map[string]any{"operationId": "episode-fields-reset", "expectedRevision": 0, "manualWatched": false})
	resetEpisode := read(f.viewer.ID)[0]
	if reset.Code != http.StatusOK || resetEpisode.Progress != nil || resetEpisode.ProgressUpdatedAt != nil {
		t.Fatalf("reset retained old checkpoint: %d %s", reset.Code, reset.Body)
	}
	record(episodes[0], versions[1], medialibrary.WatchEvent{Sequence: 1, PositionMs: duration, DurationMs: &duration, Ended: true})
	if completed := read(f.viewer.ID)[0]; completed.Progress == nil || *completed.Progress != 1 || completed.ProgressUpdatedAt == nil || *completed.ProgressUpdatedAt <= 0 {
		t.Fatalf("natural completion: %+v", completed)
	}
	video := filepath.Join(f.root, "films", "show", versions[1].DisplayName)
	if err := os.WriteFile(video, []byte("replaced native timeline"), 0o600); err != nil {
		t.Fatal(err)
	}
	if replaced := read(f.viewer.ID)[0]; replaced.Progress != nil || replaced.ProgressUpdatedAt != nil {
		t.Fatal("replaced native timeline retained progress")
	}
	owner, err := f.h.storage.Users.Get(f.h.server.Root, f.owner.ID)
	if err != nil {
		t.Fatal(err)
	}
	owner.Rules = []rules.Rule{{Path: "/films/show/Series.S01E01.nfo", Allow: false}}
	if err := f.h.storage.Users.Update(owner, "Rules"); err != nil {
		t.Fatal(err)
	}
	if read(f.viewer.ID)[0].Overview != nil {
		t.Fatal("revoked metadata plot was exposed")
	}
}
