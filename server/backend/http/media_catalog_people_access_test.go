package fbhttp

import (
	"database/sql"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/mediametadata"
	"github.com/Kkwans/nas-file-browser/backend/rules"
)

func addCatalogPersonCredit(t *testing.T, f *mediaScanHTTPFixture, itemID, personID, name, kind string) {
	t.Helper()
	credit, err := json.Marshal(mediametadata.Credit{Kind: kind, Fields: map[string][]string{"name": {name}},
		ExternalIDs: []mediametadata.ExternalID{{Provider: "tmdb", Value: personID}}})
	if err != nil {
		t.Fatal(err)
	}
	if err := f.store.WithTx(t.Context(), func(tx *sql.Tx) error {
		_, err := tx.Exec(`UPDATE item_provider_match SET document_json=json_insert(document_json,'$.item.credits[#]',json(?)) WHERE item_id=?`, string(credit), itemID)
		return err
	}); err != nil {
		t.Fatal(err)
	}
}

func TestCatalogPeopleLiveAuthorization(t *testing.T) {
	f, libraryID, ids := newCatalogPersonFixture(t)
	owner, viewer := f.owner.ID, f.viewer.ID
	addCatalogPersonCredit(t, f, ids["电影乙"], "8", "别名", "writer")
	library, err := f.store.GetLibrary(t.Context(), owner, libraryID)
	if err != nil {
		t.Fatal(err)
	}
	grant, err := f.store.GrantMember(t.Context(), owner, libraryID, library.Revision, viewer, medialibrary.RoleViewer)
	if err != nil {
		t.Fatal(err)
	}
	device := f.catalogDeviceLogin(t, viewer)
	const base = "/api/media-library/v1/catalog/people?q="
	read := func(deviceLogin bool, target string) *httptest.ResponseRecorder {
		if deviceLogin {
			return f.catalogDeviceGet(device.Token, target)
		}
		return f.call(t, viewer, http.MethodGet, target, nil)
	}
	assertEmpty := func(r *httptest.ResponseRecorder) {
		t.Helper()
		var page catalogPersonPage
		if r.Code != http.StatusOK || json.Unmarshal(r.Body.Bytes(), &page) != nil || page.Items == nil ||
			len(page.Items) != 0 || page.HasMore || page.NextCursor != "" || strings.Contains(r.Body.String(), libraryID) {
			t.Errorf("expected empty authorized results: %d %s", r.Code, r.Body)
		}
	}
	f.h.server.DisableMediaLibrarySharing = true
	for _, deviceLogin := range []bool{false, true} {
		for _, preview := range []string{"0", "1"} {
			target := base + url.QueryEscape("张") + "&preview=" + preview
			assertEmpty(read(deviceLogin, target))
			if r := read(deviceLogin, target+"&libraryId="+libraryID); r.Code != http.StatusNotFound || !strings.Contains(r.Body.String(), `"code":"not_found_or_forbidden"`) {
				t.Errorf("disabled library search: %d %s", r.Code, r.Body)
			}
		}
	}
	f.h.server.DisableMediaLibrarySharing = false
	for _, preview := range []string{"0", "1"} {
		r := read(true, base+url.QueryEscape("张")+"&preview="+preview)
		var page catalogPersonPage
		if r.Code != http.StatusOK || json.Unmarshal(r.Body.Bytes(), &page) != nil || len(page.Items) != 1 ||
			page.Items[0].Name != "张三" || !slices.Equal(page.Items[0].Roles, []string{"演员", "编剧"}) ||
			page.Items[0].PreviewTitle != "电影甲" || preview == "1" && len(page.Items[0].Preview) != 2 ||
			preview == "0" && (len(page.Items[0].Preview) != 0 || page.Items[0].Portrait != nil) {
			t.Errorf("authorized occupations or works missing: %d %s", r.Code, r.Body)
		}
	}
	principal, err := f.h.storage.Users.Get(f.h.server.Root, owner)
	if err != nil {
		t.Fatal(err)
	}
	principal.Rules = []rules.Rule{{Path: "/films/电影乙.mkv", Allow: false}}
	if err := f.h.storage.Users.Update(principal, "Rules"); err != nil {
		t.Fatal(err)
	}
	for _, deviceLogin := range []bool{false, true} {
		for _, preview := range []string{"0", "1"} {
			for _, hidden := range []string{"别名", "李四"} {
				assertEmpty(read(deviceLogin, base+url.QueryEscape(hidden)+"&preview="+preview))
			}
			r := read(deviceLogin, base+url.QueryEscape("张")+"&preview="+preview)
			var page catalogPersonPage
			if r.Code != http.StatusOK || json.Unmarshal(r.Body.Bytes(), &page) != nil || len(page.Items) != 1 ||
				strings.Contains(r.Body.String(), "电影乙") || strings.Contains(r.Body.String(), ids["电影乙"]) {
				t.Errorf("authorized search: %d %s", r.Code, r.Body)
				continue
			}
			p := page.Items[0]
			if p.Ref != (catalogPersonRef{libraryID, "tmdb_person_8"}) || p.Name != "张三" || p.PreviewTitle != "电影甲" ||
				len(p.Roles) != 1 || p.Roles[0] != "演员" || p.Preview == nil {
				t.Errorf("incorrect credit provenance: %+v", p)
			}
			if preview == "0" && (p.Portrait != nil || len(p.Preview) != 0) ||
				preview == "1" && (p.Portrait == nil || len(p.Preview) != 1 || p.Preview[0].Ref.ItemID != ids["电影甲"]) {
				t.Errorf("unexpected preview=%s: %+v", preview, p)
			}
		}
	}
	target := base + url.QueryEscape("张") + "&preview=0"
	if _, err := f.store.RevokeMember(t.Context(), owner, libraryID, grant.LibraryRevision, viewer); err != nil {
		t.Fatal(err)
	}
	assertEmpty(read(true, target))
	if err := f.h.storage.Devices.Revoke(device.SessionID, viewer); err != nil {
		t.Fatal(err)
	}
	if r := read(true, target); r.Code != http.StatusUnauthorized || !strings.Contains(r.Body.String(), `"code":"unauthorized"`) {
		t.Fatalf("revoked device search: %d %s", r.Code, r.Body)
	}
}

func secondPersonLibrary(t *testing.T, f *mediaScanHTTPFixture, first string) string {
	t.Helper()
	ctx, owner := t.Context(), f.owner.ID
	library, err := f.store.CreateLibrary(ctx, owner, "Second cinema")
	if err != nil {
		t.Fatal(err)
	}
	catalogFixtureWrite(t, f, "other/Another.mkv", "video")
	r := f.call(t, owner, http.MethodPost, "/api/media-library/v1/libraries/"+library.ID+"/sources/local",
		map[string]any{"operationId": "other-source", "expectedRevision": library.Revision, "wireRoot": "/films/other"})
	var source mediaLibrarySourceSummary
	if r.Code != http.StatusCreated || json.Unmarshal(r.Body.Bytes(), &source) != nil {
		t.Fatalf("second source: %d %s", r.Code, r.Body)
	}
	scanFixtureLibrary(t, f, mediaLibrarySummary{ID: library.ID}, source, "other-scan")
	policy, err := f.store.GetLibraryMetadataPolicy(ctx, owner, first)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := f.store.SetLibraryMetadataPolicy(ctx, owner, library.ID, "other-policy", 0,
		medialibrary.LibraryMetadataPolicy{Mode: medialibrary.MetadataOnlineFirst, ConnectionID: policy.ConnectionID}); err != nil {
		t.Fatal(err)
	}
	authority, err := f.store.CheckProviderUse(ctx, owner, library.ID, policy.ConnectionID)
	if err != nil {
		t.Fatal(err)
	}
	items, _ := fixtureItems(t, f, owner, library.ID, "")
	if len(items) != 1 {
		t.Fatalf("second library items: %+v", items)
	}
	revision, structure, _, err := f.store.GetBrowseItemFence(ctx, owner, library.ID, items[0].ID)
	if err != nil {
		t.Fatal(err)
	}
	document := medialibrary.ProviderMatchDocument{Item: mediametadata.Item{Kind: mediametadata.Movie, Fields: map[string][]string{"title": {"Another"}},
		Credits: []mediametadata.Credit{{Kind: "writer", Fields: map[string][]string{"name": {"张三"}}, ExternalIDs: []mediametadata.ExternalID{{Provider: "tmdb", Value: "8"}}}}}}
	if _, err := f.store.ConfirmProviderMatch(ctx, owner, "other-match", medialibrary.ProviderMatchRequest{
		LibraryID: library.ID, ItemID: items[0].ID, ConnectionID: policy.ConnectionID, Kind: "movie", ExternalID: 77,
		ItemRevision: revision, StructureRevision: structure,
	}, *authority, "zh-CN", time.Now().UnixMilli(), document, medialibrary.ProviderMatchAudit{Source: "manual"}); err != nil {
		t.Fatal(err)
	}
	return library.ID
}

func TestCatalogPeopleCursorAuthorizationAndLibraryIdentity(t *testing.T) {
	f, first, ids := newCatalogPersonFixture(t)
	second := secondPersonLibrary(t, f, first)
	addCatalogPersonCredit(t, f, ids["电影乙"], "7", "张三", "writer")
	addCatalogPersonCredit(t, f, ids["电影甲"], "9", "张三", "director")
	owner, err := f.h.storage.Users.Get(f.h.server.Root, f.owner.ID)
	if err != nil {
		t.Fatal(err)
	}
	owner.Rules = []rules.Rule{{Path: "/films/电影乙.mkv", Allow: false}}
	if err := f.h.storage.Users.Update(owner, "Rules"); err != nil {
		t.Fatal(err)
	}
	settings, err := f.h.storage.Settings.Get()
	if err != nil {
		t.Fatal(err)
	}
	d := &data{store: f.h.storage, server: f.h.server, settings: settings, user: owner}
	snapshot, err := beginCatalogSnapshot(t.Context(), d, "")
	if err != nil {
		t.Fatal(err)
	}
	const query = "张三"
	target := "/api/media-library/v1/catalog/people?q=" + url.QueryEscape(query) + "&limit=1&preview=0"
	// The first budget covers one denied work. A valid empty page must
	// advance without disclosing the skipped identity or repeating forever.
	view := newCatalogView(d)
	view.budget.remaining = catalogContinuationReserve + 2
	empty, err := view.searchPeople(t.Context(), snapshot, query, 1, false, "")
	if err != nil || len(empty.Items) != 0 || empty.PageState != "partial" || !empty.HasMore || empty.NextCursor == "" ||
		strings.Contains(empty.NextCursor, "tmdb_person_7") || strings.Contains(empty.NextCursor, ids["电影乙"]) {
		t.Fatalf("unexpected partial person search: %v, %d results, state %q", err, len(empty.Items), empty.PageState)
	}
	libs := []string{first, second}
	slices.Sort(libs)
	expected := []catalogPersonRef{{libs[0], "tmdb_person_8"}, {libs[1], "tmdb_person_8"}, {first, "tmdb_person_9"}}
	assertPage := func(r *httptest.ResponseRecorder, index int) string {
		t.Helper()
		var page catalogPersonPage
		if r.Code != http.StatusOK || json.Unmarshal(r.Body.Bytes(), &page) != nil || len(page.Items) != 1 ||
			page.Items[0].Ref != expected[index] || page.HasMore != (index < len(expected)-1) || page.HasMore != (page.NextCursor != "") {
			t.Fatalf("wrong person page %d: %d %s", index, r.Code, r.Body)
		}
		p := page.Items[0]
		if p.Ref.LibraryID == second && (p.PreviewTitle != "Another" || !slices.Equal(p.Roles, []string{"编剧"})) ||
			p.Ref.LibraryID == first && (p.PreviewTitle != "电影甲" || slices.Contains(p.Roles, "编剧")) {
			t.Fatalf("cross-library person metadata: %+v", p)
		}
		return page.NextCursor
	}
	assertPage(f.call(t, owner.ID, http.MethodGet, target+"&cursor="+url.QueryEscape(empty.NextCursor), nil), 0)
	device := f.catalogDeviceLogin(t, owner.ID)
	path := target
	var firstCursor string
	for index := range expected {
		next := assertPage(f.catalogDeviceGet(device.Token, path), index)
		if index == 0 {
			firstCursor = next
		}
		path = target + "&cursor=" + url.QueryEscape(next)
	}
	continuation := target + "&cursor=" + url.QueryEscape(firstCursor)
	other := f.catalogDeviceLogin(t, owner.ID)
	for _, r := range []*httptest.ResponseRecorder{
		f.catalogDeviceGet(other.Token, continuation),
		f.call(t, f.viewer.ID, http.MethodGet, continuation, nil),
		f.catalogDeviceGet(device.Token, strings.Replace(continuation, url.QueryEscape(query), "other", 1)),
	} {
		if r.Code != http.StatusBadRequest || !strings.Contains(r.Body.String(), `"code":"cursor_invalid"`) {
			t.Errorf("cross-scope person cursor accepted: %d %s", r.Code, r.Body)
		}
	}
	// A cursor issued before the library tie-breaker skipped every row with
	// the same person ID. Preserve that boundary until those tokens expire.
	legacy, err := newCatalogCursor(d, snapshot, `people:"":"张三":1`, "")
	if err != nil {
		t.Fatal(err)
	}
	legacy.AfterID = "tmdb_person_8"
	signed, err := encodeCatalogCursor(settings.Key, legacy)
	if err != nil {
		t.Fatal(err)
	}
	assertPage(f.call(t, owner.ID, http.MethodGet, target+"&cursor="+url.QueryEscape(signed), nil), 2)
	f.h.server.DisableMediaLibrarySharing = true
	if r := f.catalogDeviceGet(device.Token, continuation); r.Code != http.StatusConflict || !strings.Contains(r.Body.String(), `"code":"cursor_stale"`) {
		t.Fatalf("sharing policy did not invalidate continuation: %d %s", r.Code, r.Body)
	}
}

func TestCatalogPeopleResumeWithinFilteredPerson(t *testing.T) {
	f, libraryID, ids := newCatalogPersonFixture(t)
	denied, allowed := "电影甲", "电影乙"
	if ids[denied] > ids[allowed] {
		denied, allowed = allowed, denied
	}
	const query = "同一人物"
	for _, title := range []string{denied, allowed} {
		addCatalogPersonCredit(t, f, ids[title], "10", query, "director")
	}
	owner, err := f.h.storage.Users.Get(f.h.server.Root, f.owner.ID)
	if err != nil {
		t.Fatal(err)
	}
	owner.Rules = []rules.Rule{{Path: "/films/" + denied + ".mkv", Allow: false}}
	if err := f.h.storage.Users.Update(owner, "Rules"); err != nil {
		t.Fatal(err)
	}
	settings, err := f.h.storage.Settings.Get()
	if err != nil {
		t.Fatal(err)
	}
	d := &data{store: f.h.storage, server: f.h.server, settings: settings, user: owner}
	snapshot, err := beginCatalogSnapshot(t.Context(), d, libraryID)
	if err != nil {
		t.Fatal(err)
	}
	view := newCatalogView(d)
	view.budget.remaining = catalogContinuationReserve + 2
	empty, err := view.searchPeople(t.Context(), snapshot, query, 1, false, "")
	if err != nil || len(empty.Items) != 0 || !empty.HasMore || empty.NextCursor == "" {
		t.Fatalf("denied first match did not yield a continuation: %v, %d results", err, len(empty.Items))
	}
	next := newCatalogView(d)
	next.budget.remaining = catalogContinuationReserve + 2
	result, err := next.searchPeople(t.Context(), snapshot, query, 1, false, empty.NextCursor)
	if err != nil || result.HasMore || len(result.Items) != 1 || result.Items[0].PreviewTitle != allowed ||
		result.Items[0].Ref != (catalogPersonRef{libraryID, "tmdb_person_10"}) || len(result.Items[0].Preview) != 0 {
		t.Fatalf("same person lost after hidden work: %v, %d results", err, len(result.Items))
	}
}
