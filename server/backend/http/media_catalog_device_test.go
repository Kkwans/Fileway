package fbhttp

import (
	"encoding/json"
	"net/http"
	"strings"
	"testing"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/rules"
)

func TestCatalogDeviceSearchExactRoutes(t *testing.T) {
	const catalog = "/api/media-library/v1/catalog/"
	for _, route := range []string{"people", "people/tmdb_person_8/works", "files", "collections", "collections/nfo_collection_a/works"} {
		path := catalog + route
		if !deviceMediaRoute(http.MethodGet, path, 7) {
			t.Errorf("device GET rejected: %s", path)
		}
		for _, method := range []string{http.MethodHead, http.MethodPost, http.MethodPut, http.MethodPatch, http.MethodDelete, http.MethodOptions} {
			if deviceMediaRoute(method, path, 7) {
				t.Errorf("unexpected device method: %s %s", method, path)
			}
		}
		for _, other := range []string{path + "/", path + "/other", strings.TrimPrefix(path, "/api/")} {
			if deviceMediaRoute(http.MethodGet, other, 7) {
				t.Errorf("unexpected device route: %s", other)
			}
		}
	}
	for _, path := range []string{
		catalog + "people//works", catalog + "people/./works", catalog + "people/../works",
		catalog + "people/8", catalog + "people/8/other", catalog + "people/8/other/works",
		catalog + "collections//works", catalog + "collections/./works", catalog + "collections/../works",
		catalog + "collections/8", catalog + "collections/8/other", catalog + "collections/8/other/works",
		catalog + "unknown/8/works", catalog + "files/8/works", catalog + "unknown",
		"/api/media-library/v1/provider-status", "/api/media-library/v1/provider-connections",
		"/api/media-library/v1/libraries/lib/members", "/api/media-library/v1/libraries/lib/sources",
	} {
		if deviceMediaRoute(http.MethodGet, path, 7) {
			t.Errorf("unexpected device route: %s", path)
		}
	}
}

func TestCatalogDevicePersonWorksLiveAuthorization(t *testing.T) {
	f, libraryID, ids := newCatalogPersonFixture(t)
	owner, viewer := f.owner.ID, f.viewer.ID
	device := f.catalogDeviceLogin(t, viewer)
	base := "/api/media-library/v1/libraries/" + libraryID
	target := "/api/media-library/v1/catalog/people/tmdb_person_8/works?libraryId=" + libraryID + "&limit=20"
	assertDenied := func(signed string, status int, code string) {
		t.Helper()
		r := f.catalogDeviceGet(signed, target)
		if r.Code != status || !strings.Contains(r.Body.String(), `"code":"`+code+`"`) {
			t.Fatalf("expected %d %s, got %d %s", status, code, r.Code, r.Body)
		}
		for _, private := range []string{libraryID, ids["电影甲"], "张三", "电影甲", "tmdb_person_8"} {
			if strings.Contains(r.Body.String(), private) {
				t.Fatalf("unauthorized response exposed catalog data: %s", r.Body)
			}
		}
	}
	assertDenied(f.invalidCatalogDeviceToken(t, device.SessionID, owner, "media"), http.StatusUnauthorized, "unauthorized")
	assertDenied(f.invalidCatalogDeviceToken(t, device.SessionID, viewer, "other"), http.StatusUnauthorized, "unauthorized")
	assertDenied(device.Token, http.StatusNotFound, "not_found_or_forbidden")
	library, err := f.store.GetLibrary(t.Context(), owner, libraryID)
	if err != nil {
		t.Fatal(err)
	}
	grant, err := f.store.GrantMember(t.Context(), owner, libraryID, library.Revision, viewer, medialibrary.RoleViewer)
	if err != nil {
		t.Fatal(err)
	}
	detail := f.catalogDeviceGet(device.Token, base+"/items/"+ids["电影甲"])
	var item mediaItemDetail
	if detail.Code != http.StatusOK || json.Unmarshal(detail.Body.Bytes(), &item) != nil || len(item.Credits) != 1 ||
		item.Credits[0].PersonID != "tmdb_person_8" || item.Credits[0].Name != "张三" {
		t.Fatalf("device detail credit: %d %s", detail.Code, detail.Body)
	}
	r := f.catalogDeviceGet(device.Token, target)
	var page catalogCardPage
	if r.Code != http.StatusOK || json.Unmarshal(r.Body.Bytes(), &page) != nil || len(page.Items) != 1 ||
		page.Items[0].Ref.LibraryID != libraryID || page.Items[0].Ref.ItemID != ids["电影甲"] || page.HasMore ||
		strings.Contains(r.Body.String(), "/films/") || strings.Contains(r.Body.String(), ids["电影乙"]) {
		t.Fatalf("device person works: %d %s", r.Code, r.Body)
	}
	if r := f.catalogDeviceGet(device.Token, base+"/members"); r.Code != http.StatusForbidden {
		t.Fatalf("device passed management gate: %d", r.Code)
	}
	f.h.server.DisableMediaLibrarySharing = true
	assertDenied(device.Token, http.StatusNotFound, "not_found_or_forbidden")
	f.h.server.DisableMediaLibrarySharing = false
	principal, err := f.h.storage.Users.Get(f.h.server.Root, owner)
	if err != nil {
		t.Fatal(err)
	}
	principal.Rules = []rules.Rule{{Path: "/films/电影甲.mkv", Allow: false}}
	if err := f.h.storage.Users.Update(principal, "Rules"); err != nil {
		t.Fatal(err)
	}
	if r := f.catalogDeviceGet(device.Token, target); r.Code != http.StatusOK || !strings.Contains(r.Body.String(), `"items":[]`) ||
		strings.Contains(r.Body.String(), ids["电影甲"]) || strings.Contains(r.Body.String(), "电影甲") {
		t.Fatalf("restricted source leaked: %d %s", r.Code, r.Body)
	}
	revoked, err := f.store.RevokeMember(t.Context(), owner, libraryID, grant.LibraryRevision, viewer)
	if err != nil {
		t.Fatal(err)
	}
	assertDenied(device.Token, http.StatusNotFound, "not_found_or_forbidden")
	if err := f.h.storage.Devices.Revoke(device.SessionID, viewer); err != nil {
		t.Fatal(err)
	}
	assertDenied(device.Token, http.StatusUnauthorized, "unauthorized")
	ownerDevice := f.catalogDeviceLogin(t, owner)
	if _, err := f.store.ArchiveLibrary(t.Context(), owner, libraryID, revoked.LibraryRevision); err != nil {
		t.Fatal(err)
	}
	assertDenied(ownerDevice.Token, http.StatusNotFound, "not_found_or_forbidden")
}

func TestCatalogDeviceFilesAndCollectionsLiveAuthorization(t *testing.T) {
	f := newMediaScanHTTPFixture(t)
	for _, name := range []string{"Echo", "Echo hidden"} {
		catalogFixtureWrite(t, f, "Private/"+name+".mkv", "video")
		catalogFixtureWrite(t, f, "Private/"+name+".nfo", "<movie><title>"+name+"</title><set><name>Anthology</name></set></movie>")
	}
	library, source := f.libraryAndSource(t)
	scanFixtureLibrary(t, f, library, source, "device-catalog-search")
	viewer := f.viewer.ID
	if _, err := f.store.GrantMember(t.Context(), f.owner.ID, library.ID, source.LibraryRevision, viewer, medialibrary.RoleViewer); err != nil {
		t.Fatal(err)
	}
	const catalog = "/api/media-library/v1/catalog/"
	const files = catalog + "files?q=Echo"
	const collections = catalog + "collections?q=Anthology"
	f.h.server.DisableMediaLibrarySharing = true
	for _, target := range []string{files, collections} {
		r := f.call(t, viewer, http.MethodGet, target, nil)
		if r.Code != http.StatusOK || !strings.Contains(r.Body.String(), `"items":[]`) || strings.Contains(r.Body.String(), library.ID) {
			t.Fatalf("disabled shared library influenced global %s: %d %s", target, r.Code, r.Body)
		}
	}
	f.h.server.DisableMediaLibrarySharing = false
	owner, err := f.h.storage.Users.Get(f.h.server.Root, f.owner.ID)
	if err != nil {
		t.Fatal(err)
	}
	owner.Rules = []rules.Rule{{Path: "/films/Private/Echo hidden.mkv", Allow: false}}
	if err := f.h.storage.Users.Update(owner, "Rules"); err != nil {
		t.Fatal(err)
	}
	device := f.catalogDeviceLogin(t, viewer)
	read := func(target string, page any) {
		t.Helper()
		r := f.catalogDeviceGet(device.Token, target)
		if r.Code != http.StatusOK || json.Unmarshal(r.Body.Bytes(), page) != nil {
			t.Fatalf("device catalog %s: %d %s", target, r.Code, r.Body)
		}
		for _, private := range []string{"Private/", "Echo hidden", `"locator"`, `"path"`} {
			if strings.Contains(r.Body.String(), private) {
				t.Fatalf("device catalog exposed restricted data: %s", r.Body)
			}
		}
	}
	var matches catalogFilePage
	read(files, &matches)
	if len(matches.Items) != 1 || matches.Items[0].FileName != "Echo.mkv" || matches.HasMore {
		t.Fatalf("expected one authorized filename: %+v", matches)
	}
	ref := matches.Items[0].Card.Ref
	var groups catalogCollectionPage
	read(collections, &groups)
	if len(groups.Items) != 1 || groups.Items[0].Name != "Anthology" || len(groups.Items[0].Preview) != 1 ||
		groups.Items[0].Preview[0].Ref != ref || groups.Items[0].Ref.LibraryID != library.ID || groups.HasMore {
		t.Fatalf("expected authorized collection preview: %+v", groups)
	}
	works := catalog + "collections/" + groups.Items[0].Ref.CollectionID + "/works?libraryId=" + library.ID
	var cards catalogCardPage
	read(works, &cards)
	if len(cards.Items) != 1 || cards.Items[0].Ref != ref || cards.HasMore {
		t.Fatalf("expected authorized collection work: %+v", cards)
	}
	f.h.server.DisableMediaLibrarySharing = true
	for _, target := range []string{files, collections} {
		if r := f.catalogDeviceGet(device.Token, target); r.Code != http.StatusOK || !strings.Contains(r.Body.String(), `"items":[]`) || strings.Contains(r.Body.String(), library.ID) {
			t.Fatalf("shared results exposed to device: %d %s", r.Code, r.Body)
		}
	}
	for _, target := range []string{files + "&libraryId=" + library.ID, collections + "&libraryId=" + library.ID, works} {
		if r := f.catalogDeviceGet(device.Token, target); r.Code != http.StatusNotFound || !strings.Contains(r.Body.String(), `"code":"not_found_or_forbidden"`) {
			t.Fatalf("disabled library accessible: %d %s", r.Code, r.Body)
		}
	}
	f.h.server.DisableMediaLibrarySharing = false
	owner.Rules = append(owner.Rules, rules.Rule{Path: "/films/Private/Echo.nfo", Allow: false})
	if err := f.h.storage.Users.Update(owner, "Rules"); err != nil {
		t.Fatal(err)
	}
	for _, target := range []string{collections, works} {
		if r := f.catalogDeviceGet(device.Token, target); r.Code != http.StatusOK || !strings.Contains(r.Body.String(), `"items":[]`) || strings.Contains(r.Body.String(), "Anthology") {
			t.Fatalf("restricted collection metadata leaked: %d %s", r.Code, r.Body)
		}
	}
}
