package fbhttp

import (
	"database/sql"
	"encoding/json"
	"fmt"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/rules"
)

func snapshotPage(t *testing.T, f *mediaScanHTTPFixture, actor uint, path string) catalogCardPage {
	t.Helper()
	for tries := 0; tries < 20; tries++ {
		response := f.call(t, actor, http.MethodGet, path, nil)
		var page catalogCardPage
		if response.Code != http.StatusOK || json.Unmarshal(response.Body.Bytes(), &page) != nil {
			t.Fatalf("query %s: %d %s", path, response.Code, response.Body)
		}
		if page.PageState != "preparing" {
			return page
		}
		if len(page.Items) != 0 || !page.HasMore || page.NextCursor == "" {
			t.Fatalf("incomplete snapshot was published: %+v", page)
		}
		path = strings.Split(path, "&cursor=")[0] + "&cursor=" + url.QueryEscape(page.NextCursor)
	}
	t.Fatal("snapshot failed to finish")
	return catalogCardPage{}
}

func TestCatalogSnapshotGlobalOrderingFacetPrivacyAndCursor(t *testing.T) {
	f := newMediaScanHTTPFixture(t)
	files := map[string]string{
		"a.mkv": "a", "a.nfo": `<movie><title>Beta</title><year>2021</year><premiered>2021-07-01</premiered><genre>Drama</genre><country>CN</country><ratings><rating name="douban"><value>8</value></rating></ratings></movie>`,
		"b.mkv": "b", "b.nfo": `<movie><title>Alpha</title><year>2021</year><premiered>2021-03-01</premiered><genre>Comedy</genre><country>CN</country><ratings><rating name="douban"><value>9</value></rating></ratings></movie>`,
		"c.mkv": "c", "c.nfo": `<movie><title>Gamma</title><year>2019</year><genre>Drama</genre><country>US</country><ratings><rating name="tomatometerallcritics"><value>99</value></rating></ratings></movie>`,
		"hidden.mkv": "h", "hidden.nfo": `<movie><title>Private title</title><genre>Private genre</genre><country>XX</country><ratings><rating name="douban"><value>10</value></rating></ratings></movie>`,
	}
	for name, content := range files {
		catalogFixtureWrite(t, f, name, content)
	}
	library, source := f.libraryAndSource(t)
	scanFixtureLibrary(t, f, library, source, "snapshot-sort")
	grant := f.call(t, f.owner.ID, http.MethodPut, fmt.Sprintf("/api/media-library/v1/libraries/%s/members/%d", library.ID, f.viewer.ID), map[string]any{"operationId": "snapshot-share", "expectedRevision": source.LibraryRevision, "role": "viewer"})
	if grant.Code != http.StatusOK {
		t.Fatal(grant.Code, grant.Body)
	}
	owner, err := f.h.storage.Users.Get(f.h.server.Root, f.owner.ID)
	if err != nil {
		t.Fatal(err)
	}
	owner.Rules = []rules.Rule{{Path: "/films/hidden.nfo", Allow: false}}
	if err = f.h.storage.Users.Update(owner, "Rules"); err != nil {
		t.Fatal(err)
	}
	base := "/api/media-library/v1/catalog/items?sort=title&direction=asc&limit=1"
	first := snapshotPage(t, f, f.viewer.ID, base)
	if len(first.Items) != 1 || first.Items[0].Title != "Alpha" || !first.HasMore {
		t.Fatalf("first title page: %+v", first)
	}
	second := snapshotPage(t, f, f.viewer.ID, base+"&cursor="+url.QueryEscape(first.NextCursor))
	if len(second.Items) != 1 || second.Items[0].Title != "Beta" {
		t.Fatalf("second title page: %+v", second)
	}
	wrong := f.call(t, f.viewer.ID, http.MethodGet, strings.Replace(base, "direction=asc", "direction=desc", 1)+"&cursor="+url.QueryEscape(first.NextCursor), nil)
	if wrong.Code != http.StatusBadRequest {
		t.Fatalf("cross-query cursor accepted: %d %s", wrong.Code, wrong.Body)
	}
	other := f.call(t, f.owner.ID, http.MethodGet, base+"&cursor="+url.QueryEscape(first.NextCursor), nil)
	if other.Code != http.StatusBadRequest {
		t.Fatalf("cross-account cursor accepted: %d %s", other.Code, other.Body)
	}
	rating := snapshotPage(t, f, f.viewer.ID, "/api/media-library/v1/catalog/items?sort=rating&limit=10")
	if len(rating.Items) != 4 || rating.Items[0].Title != "Alpha" || rating.Items[1].Title != "Beta" || rating.Items[2].PrimaryRating != nil && rating.Items[2].PrimaryRating.Metric == "user_average" {
		t.Fatalf("comparable rating order: %+v", rating.Items)
	}
	released := snapshotPage(t, f, f.viewer.ID, "/api/media-library/v1/catalog/items?sort=released&direction=asc&limit=10")
	if len(released.Items) != 4 || released.Items[0].Title != "Gamma" || released.Items[1].Title != "Alpha" || released.Items[2].Title != "Beta" {
		t.Fatalf("release order: %+v", released.Items)
	}
	search := snapshotPage(t, f, f.viewer.ID, "/api/media-library/v1/catalog/items?sort=title&q=alp&limit=10")
	if len(search.Items) != 1 || search.Items[0].Title != "Alpha" {
		t.Fatalf("search sort: %+v", search.Items)
	}
	response := f.call(t, f.viewer.ID, http.MethodGet, "/api/media-library/v1/catalog/facets?genre=Drama", nil)
	var facets catalogFacets
	// Opaque revision tokens may contain "XX" by chance. Check the returned
	// facet identifiers and labels, not substrings of the random revision.
	private := func(f catalogFacet) bool {
		return strings.Contains(strings.ToLower(f.ID), "private") || strings.Contains(f.Label, "Private") ||
			strings.EqualFold(f.ID, "XX") || strings.EqualFold(f.Label, "XX")
	}
	if response.Code != http.StatusOK || json.Unmarshal(response.Body.Bytes(), &facets) != nil || facets.PageState != "ready" ||
		!slices.ContainsFunc(facets.Genres, func(f catalogFacet) bool { return f.Label == "Comedy" }) ||
		slices.ContainsFunc(facets.Genres, private) || slices.ContainsFunc(facets.Countries, private) {
		t.Fatalf("facet privacy and alternative: %d %s", response.Code, response.Body)
	}
	nfo := snapshotPage(t, f, f.viewer.ID, "/api/media-library/v1/catalog/items?identificationSource=nfo&limit=10")
	if len(nfo.Items) != 3 {
		t.Fatalf("visible NFO evidence: %+v", nfo.Items)
	}
	unmatched := snapshotPage(t, f, f.viewer.ID, "/api/media-library/v1/catalog/items?identificationSource=unmatched&limit=10")
	if len(unmatched.Items) != 1 || strings.Contains(unmatched.Items[0].Title, "Private") {
		t.Fatalf("hidden NFO leaked: %+v", unmatched.Items)
	}
	statePath := fmt.Sprintf("/api/media-library/v1/libraries/%s/items/%s/user-state", library.ID, first.Items[0].Ref.ItemID)
	write := f.call(t, f.viewer.ID, http.MethodPatch, statePath, map[string]any{"operationId": "snapshot-favorite", "expectedRevision": 0, "favorite": true})
	if write.Code != http.StatusOK {
		t.Fatal(write.Code, write.Body)
	}
	stale := f.call(t, f.viewer.ID, http.MethodGet, base+"&cursor="+url.QueryEscape(second.NextCursor), nil)
	if stale.Code != http.StatusConflict {
		t.Fatalf("changed user state did not invalidate snapshot: %d %s", stale.Code, stale.Body)
	}
	favorites := snapshotPage(t, f, f.viewer.ID, "/api/media-library/v1/catalog/items?favorite=true&limit=10")
	if len(favorites.Items) != 1 || favorites.Items[0].Ref.ItemID != first.Items[0].Ref.ItemID {
		t.Fatalf("favorite filter: %+v", favorites.Items)
	}
	ownerFavorites := snapshotPage(t, f, f.owner.ID, "/api/media-library/v1/catalog/items?favorite=true&limit=10")
	if len(ownerFavorites.Items) != 0 {
		t.Fatal("favorites crossed accounts")
	}
	row := f.call(t, f.viewer.ID, http.MethodGet, "/api/media-library/v1/home/rows/favorites", nil)
	if row.Code != http.StatusOK || !strings.Contains(row.Body.String(), `"state":"ready"`) || !strings.Contains(row.Body.String(), `"title":"Alpha"`) {
		t.Fatalf("favorite row: %d %s", row.Code, row.Body)
	}
	for _, invalid := range []string{"sort=title&direction=sideways", "watchState=no", "favorite=false", "bogus=1", "sort=id&sort=title"} {
		bad := f.call(t, f.viewer.ID, http.MethodGet, "/api/media-library/v1/catalog/items?"+invalid, nil)
		if bad.Code != http.StatusUnprocessableEntity {
			t.Fatalf("unsupported query %s: %d %s", invalid, bad.Code, bad.Body)
		}
	}
}

func TestCatalogSnapshotPreparationDoesNotPublishPartialRanking(t *testing.T) {
	f := newMediaScanHTTPFixture(t)
	catalogFixtureWrite(t, f, "visible.mkv", "video")
	library, source := f.libraryAndSource(t)
	scanFixtureLibrary(t, f, library, source, "snapshot-preparing")
	if err := f.store.WithTx(t.Context(), func(tx *sql.Tx) error {
		for i := 0; i < 1050; i++ {
			if _, err := tx.Exec(`INSERT INTO library_item(id,library_id,kind,title,created_at) VALUES(?,?,'video','hidden',1)`, fmt.Sprintf("000snapshot%04d", i), library.ID); err != nil {
				return err
			}
		}
		return nil
	}); err != nil {
		t.Fatal(err)
	}
	path := "/api/media-library/v1/catalog/items?sort=title&limit=1"
	response := f.call(t, f.owner.ID, http.MethodGet, path, nil)
	var first catalogCardPage
	if response.Code != http.StatusOK || json.Unmarshal(response.Body.Bytes(), &first) != nil || first.PageState != "preparing" || len(first.Items) != 0 || first.NextCursor == "" {
		t.Fatalf("partial ranking published: %d %s", response.Code, response.Body)
	}
	last := snapshotPage(t, f, f.owner.ID, path+"&cursor="+url.QueryEscape(first.NextCursor))
	if last.PageState != "ready" || len(last.Items) != 1 || last.Items[0].Title != "visible" {
		t.Fatalf("preparation continuation: %+v", last)
	}
}

func TestCatalogWatchFilterUsesCurrentAccountAndNativeTimeline(t *testing.T) {
	f := newMediaAccessFixture(t)
	actor := f.f.viewer.ID
	start := func() string {
		t.Helper()
		resolve := f.f.call(t, actor, http.MethodPost, f.base+"/playback-resolutions", map[string]any{"editionId": f.variant.EditionID, "variantId": f.variant.VariantID, "bindingId": f.variant.BindingID, "watchProgress": true})
		var playback testMediaResolution
		if resolve.Code != http.StatusOK || json.Unmarshal(resolve.Body.Bytes(), &playback) != nil || playback.SessionID == "" {
			t.Fatalf("resolve: %d %s", resolve.Code, resolve.Body)
		}
		return "/api/media-library/v1/playback-sessions/" + playback.SessionID + "/progress"
	}
	path := start()
	event := f.f.call(t, actor, http.MethodPost, path, medialibrary.WatchEvent{Sequence: 1, PositionMs: 30000})
	if event.Code != http.StatusOK {
		t.Fatal(event.Code, event.Body)
	}
	progress := snapshotPage(t, f.f, actor, "/api/media-library/v1/catalog/items?watchState=in_progress")
	if len(progress.Items) != 1 {
		t.Fatalf("current progress missing: %+v", progress)
	}
	other := snapshotPage(t, f.f, f.f.owner.ID, "/api/media-library/v1/catalog/items?watchState=in_progress")
	if len(other.Items) != 0 {
		t.Fatal("progress crossed accounts")
	}
	reset := f.f.call(t, actor, http.MethodPatch, f.base+"/user-state", map[string]any{"operationId": "snapshot-reset", "expectedRevision": 0, "manualWatched": false})
	if reset.Code != http.StatusOK {
		t.Fatal(reset.Code, reset.Body)
	}
	if len(snapshotPage(t, f.f, actor, "/api/media-library/v1/catalog/items?watchState=in_progress").Items) != 0 ||
		len(snapshotPage(t, f.f, actor, "/api/media-library/v1/catalog/items?watchState=unwatched").Items) != 1 {
		t.Fatal("reset did not fence old progress")
	}
	newPath := start()
	newEvent := f.f.call(t, actor, http.MethodPost, newPath, medialibrary.WatchEvent{Sequence: 1, PositionMs: 10000})
	if newEvent.Code != http.StatusOK {
		t.Fatalf("new progress after reset: %d %s", newEvent.Code, newEvent.Body)
	}
	if len(snapshotPage(t, f.f, actor, "/api/media-library/v1/catalog/items?watchState=in_progress").Items) != 1 {
		t.Fatal("new progress after reset remained unwatched")
	}
	// A file replacement invalidates even a matching database checkpoint.
	video := filepath.Join(f.f.root, "films", f.variant.DisplayName)
	info, err := os.Stat(video)
	if err != nil {
		t.Fatal(err)
	}
	changed := append([]byte(nil), f.video...)
	changed[0] ^= 1
	if err = os.WriteFile(video, changed, info.Mode().Perm()); err != nil {
		t.Fatal(err)
	}
	if err = os.Chtimes(video, time.Now(), info.ModTime()); err != nil {
		t.Fatal(err)
	}
	stale := snapshotPage(t, f.f, actor, "/api/media-library/v1/catalog/items?watchState=in_progress")
	if len(stale.Items) != 0 {
		t.Fatal("replaced native timeline kept old progress")
	}
}

func TestCatalogSeriesWatchAggregatesAllVisibleEpisodes(t *testing.T) {
	f := newMediaScanHTTPFixture(t)
	catalogFixtureWrite(t, f, "show/tvshow.nfo", `<tvshow><title>Series</title></tvshow>`)
	catalogFixtureWrite(t, f, "show/Series.S01E01.mkv", "one")
	catalogFixtureWrite(t, f, "show/Series.S01E02.mkv", "two")
	library, source := f.libraryAndSource(t)
	scanFixtureLibrary(t, f, library, source, "snapshot-series")
	series := snapshotPage(t, f, f.owner.ID, "/api/media-library/v1/catalog/items?structureKind=series&watchState=unwatched")
	if len(series.Items) != 1 {
		t.Fatalf("new series should be unwatched: %+v", series.Items)
	}
	seriesID := series.Items[0].Ref.ItemID
	base := fmt.Sprintf("/api/media-library/v1/libraries/%s/items/%s", library.ID, seriesID)
	seasonsResponse := f.call(t, f.owner.ID, http.MethodGet, base+"/seasons", nil)
	var seasons catalogStructurePage[catalogSeason]
	if seasonsResponse.Code != http.StatusOK || json.Unmarshal(seasonsResponse.Body.Bytes(), &seasons) != nil || len(seasons.Items) != 1 {
		t.Fatalf("seasons: %d %s", seasonsResponse.Code, seasonsResponse.Body)
	}
	episodesResponse := f.call(t, f.owner.ID, http.MethodGet, base+"/episodes?seasonId="+url.QueryEscape(seasons.Items[0].SeasonID), nil)
	var episodes catalogStructurePage[catalogEpisode]
	if episodesResponse.Code != http.StatusOK || json.Unmarshal(episodesResponse.Body.Bytes(), &episodes) != nil || len(episodes.Items) != 2 {
		t.Fatalf("episodes: %d %s", episodesResponse.Code, episodesResponse.Body)
	}
	mark := func(itemID, operation string, expected int64, watched bool) {
		t.Helper()
		path := fmt.Sprintf("/api/media-library/v1/libraries/%s/items/%s/user-state", library.ID, itemID)
		response := f.call(t, f.owner.ID, http.MethodPatch, path, map[string]any{"operationId": operation, "expectedRevision": expected, "manualWatched": watched})
		if response.Code != http.StatusOK {
			t.Fatalf("mark %s: %d %s", itemID, response.Code, response.Body)
		}
	}
	query := func(state string) int {
		return len(snapshotPage(t, f, f.owner.ID, "/api/media-library/v1/catalog/items?structureKind=series&watchState="+state).Items)
	}
	mark(episodes.Items[0].EpisodeID, "episode-one-watched", 0, true)
	if query("in_progress") != 1 || query("watched") != 0 {
		t.Fatal("partially watched series did not remain in progress")
	}
	owner, err := f.h.storage.Users.Get(f.h.server.Root, f.owner.ID)
	if err != nil {
		t.Fatal(err)
	}
	owner.Rules = []rules.Rule{{Path: "/films/show/Series.S01E02.mkv", Allow: false}}
	if err = f.h.storage.Users.Update(owner, "Rules"); err != nil {
		t.Fatal(err)
	}
	if query("watched") != 1 {
		t.Fatal("hidden episode changed the visible aggregation")
	}
	owner.Rules = nil
	if err = f.h.storage.Users.Update(owner, "Rules"); err != nil {
		t.Fatal(err)
	}
	if query("in_progress") != 1 {
		t.Fatal("restored episode was omitted from the aggregate")
	}
	mark(episodes.Items[1].EpisodeID, "episode-two-watched", 0, true)
	if query("watched") != 1 {
		t.Fatal("all visible episodes watched did not complete the series")
	}
	catalogFixtureWrite(t, f, "show/Series.S01E03.mkv", "three")
	scanFixtureLibrary(t, f, library, source, "snapshot-series-new-episode")
	if query("in_progress") != 1 || query("watched") != 0 {
		t.Fatal("new unwatched episode did not update the aggregate")
	}
	mark(seriesID, "series-manual-watched", 0, true)
	if query("watched") != 1 {
		t.Fatal("explicit series decision did not take precedence")
	}
	episodeBase := fmt.Sprintf("/api/media-library/v1/libraries/%s/items/%s", library.ID, episodes.Items[0].EpisodeID)
	variantsResponse := f.call(t, f.owner.ID, http.MethodGet, episodeBase+"/variants", nil)
	var variants struct {
		Items []mediaVariantResponse `json:"items"`
	}
	if variantsResponse.Code != http.StatusOK || json.Unmarshal(variantsResponse.Body.Bytes(), &variants) != nil || len(variants.Items) == 0 {
		t.Fatalf("episode variants: %d %s", variantsResponse.Code, variantsResponse.Body)
	}
	start := func() testMediaResolution {
		t.Helper()
		variant := variants.Items[0]
		response := f.call(t, f.owner.ID, http.MethodPost, episodeBase+"/playback-resolutions", map[string]any{"editionId": variant.EditionID, "variantId": variant.VariantID, "bindingId": variant.BindingID, "watchProgress": true})
		var result testMediaResolution
		if response.Code != http.StatusOK || json.Unmarshal(response.Body.Bytes(), &result) != nil || result.SessionID == "" {
			t.Fatalf("episode playback: %d %s", response.Code, response.Body)
		}
		return result
	}
	previous := start()
	previousPath := "/api/media-library/v1/playback-sessions/" + previous.SessionID + "/progress"
	beforeReset := f.call(t, f.owner.ID, http.MethodPost, previousPath, medialibrary.WatchEvent{Sequence: 1, PositionMs: 1000})
	if beforeReset.Code != http.StatusOK {
		t.Fatalf("pre-reset progress: %d %s", beforeReset.Code, beforeReset.Body)
	}
	mark(seriesID, "series-manual-reset", 1, false)
	if query("unwatched") != 1 || query("in_progress") != 0 {
		t.Fatal("series reset allowed old episode decisions to return")
	}
	oldEvent := f.call(t, f.owner.ID, http.MethodPost, previousPath, medialibrary.WatchEvent{Sequence: 2, PositionMs: 2000})
	if oldEvent.Code != http.StatusConflict {
		t.Fatalf("old series progress session survived reset: %d %s", oldEvent.Code, oldEvent.Body)
	}
	newSession := start()
	newEvent := f.call(t, f.owner.ID, http.MethodPost, "/api/media-library/v1/playback-sessions/"+newSession.SessionID+"/progress", medialibrary.WatchEvent{Sequence: 1, PositionMs: 1000})
	if newEvent.Code != http.StatusOK || query("in_progress") != 1 {
		t.Fatalf("new episode timeline after reset: %d %s", newEvent.Code, newEvent.Body)
	}
	mark(episodes.Items[0].EpisodeID, "episode-one-again", 1, true)
	if query("in_progress") != 1 {
		t.Fatal("new episode decision after series reset did not count")
	}
}
