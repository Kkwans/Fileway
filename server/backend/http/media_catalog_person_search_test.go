package fbhttp

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/url"
	"strings"
	"testing"
	"time"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/mediametadata"
	"github.com/Kkwans/nas-file-browser/backend/mediaprovider"
)

func newCatalogPersonFixture(t *testing.T) (*mediaScanHTTPFixture, string, map[string]string) {
	t.Helper()
	f := newMediaScanHTTPFixture(t, func(h *trashHTTPHarness) {
		vault, err := mediaprovider.NewCredentialVault(bytes.Repeat([]byte{43}, 32))
		if err != nil {
			t.Fatal(err)
		}
		h.storage.MediaProviderVault = vault
		h.storage.TMDBHTTPClient = &http.Client{}
	})
	catalogFixtureWrite(t, f, "电影甲.mkv", "video")
	catalogFixtureWrite(t, f, "电影乙.mkv", "video")
	catalogFixtureWrite(t, f, "本地/nfo.mkv", "video")
	catalogFixtureWrite(t, f, "本地/nfo.nfo", `<movie><title>本地电影</title><actor><name>隐藏人物</name><role>演员</role></actor></movie>`)
	library, source := f.libraryAndSource(t)
	scanFixtureLibrary(t, f, library, source, "person-search-scan")
	owner := f.owner.ID
	created := f.call(t, owner, http.MethodPost, "/api/media-library/v1/provider-connections", map[string]any{
		"operationId": "person-provider", "ownerKind": "user", "token": "fixture-person-key",
	})
	var connection medialibrary.ProviderConnection
	if created.Code != http.StatusCreated || json.Unmarshal(created.Body.Bytes(), &connection) != nil {
		t.Fatal(created.Code, created.Body)
	}
	if _, err := f.store.SetLibraryMetadataPolicy(t.Context(), owner, library.ID, "person-policy", 0,
		medialibrary.LibraryMetadataPolicy{Mode: medialibrary.MetadataLocalFirst, ConnectionID: connection.ID, Language: "zh-CN", Region: "CN"}); err != nil {
		t.Fatal(err)
	}
	authority, err := f.store.CheckProviderUse(t.Context(), owner, library.ID, connection.ID)
	if err != nil {
		t.Fatal(err)
	}
	items, _ := fixtureItems(t, f, owner, library.ID, "")
	if len(items) != 3 {
		t.Fatalf("fixture items: %+v", items)
	}
	ids := make(map[string]string)
	for _, item := range items {
		ids[item.Title] = item.ID
	}
	for index, name := range []string{"张三", "李四"} {
		workTitle := []string{"电影甲", "电影乙"}[index]
		itemID := ids[workTitle]
		if itemID == "" {
			t.Fatalf("missing %q in fixture: %+v", workTitle, items)
		}
		identityResponse := f.call(t, owner, http.MethodGet, "/api/media-library/v1/libraries/"+library.ID+"/items/"+itemID+"/identification", nil)
		var identity mediaIdentificationResponse
		if identityResponse.Code != http.StatusOK || json.Unmarshal(identityResponse.Body.Bytes(), &identity) != nil {
			t.Fatal(identityResponse.Code, identityResponse.Body)
		}
		document := medialibrary.ProviderMatchDocument{Item: mediametadata.Item{Kind: mediametadata.Movie, Fields: map[string][]string{"title": {workTitle}},
			Credits: []mediametadata.Credit{{Kind: "actor", Fields: map[string][]string{"name": {name}, "role": {"演员"}},
				Artwork:     []mediametadata.ArtworkDeclaration{{Role: "portrait", Reference: "/" + []string{"zhang.jpg", "li.jpg"}[index]}},
				ExternalIDs: []mediametadata.ExternalID{{Provider: "tmdb", Value: []string{"8", "9"}[index]}}}}}}
		if _, err := f.store.ConfirmProviderMatch(t.Context(), owner, "person-match-"+name, medialibrary.ProviderMatchRequest{
			LibraryID: library.ID, ItemID: itemID, ConnectionID: connection.ID, Kind: "movie", ExternalID: int64(55 + index),
			ItemRevision: identity.ItemRevision, StructureRevision: identity.StructureRevision,
		}, *authority, "zh-CN", time.Now().UnixMilli(), document, medialibrary.ProviderMatchAudit{Source: "manual"}); err != nil {
			t.Fatal(err)
		}
	}
	return f, library.ID, ids
}

func TestCatalogPersonWorksRespectCurrentMetadataPolicy(t *testing.T) {
	f, libraryID, ids := newCatalogPersonFixture(t)
	target := "/api/media-library/v1/catalog/people/tmdb_person_8/works?libraryId=" + libraryID
	if r := f.call(t, f.owner.ID, http.MethodGet, target, nil); r.Code != http.StatusOK || !strings.Contains(r.Body.String(), ids["电影甲"]) {
		t.Fatalf("missing initial association: %d %s", r.Code, r.Body)
	}
	if _, err := f.store.SetLibraryMetadataPolicy(t.Context(), f.owner.ID, libraryID, "person-local-only", 1,
		medialibrary.LibraryMetadataPolicy{Mode: medialibrary.MetadataLocalOnly}); err != nil {
		t.Fatal(err)
	}
	if r := f.call(t, f.owner.ID, http.MethodGet, target, nil); r.Code != http.StatusOK || !strings.Contains(r.Body.String(), `"items":[]`) {
		t.Fatalf("stale provider association still visible: %d %s", r.Code, r.Body)
	}
	if detail := fixtureDetail(t, f, f.owner.ID, libraryID, ids["本地电影"]); len(detail.Credits) != 1 || detail.Credits[0].Name != "隐藏人物" {
		t.Fatalf("local credits lost: %+v", detail.Credits)
	}
}

func TestCatalogPersonSearchAndWorksUseAuthorizedOnlineCredits(t *testing.T) {
	f, libraryID, ids := newCatalogPersonFixture(t)
	owner, expectedPersonItemID := f.owner.ID, ids["电影甲"]
	if _, err := f.store.ListPersonCandidates(t.Context(), owner, medialibrary.PersonCandidateOptions{Query: "张", Limit: 20}); err != nil {
		t.Fatalf("person candidate query: %v", err)
	}
	response := f.call(t, owner, http.MethodGet, "/api/media-library/v1/catalog/people?q="+url.QueryEscape("张"), nil)
	var page catalogPersonPage
	if response.Code != http.StatusOK || json.Unmarshal(response.Body.Bytes(), &page) != nil || len(page.Items) != 1 ||
		page.Items[0].Name != "张三" || len(page.Items[0].Preview) != 1 || page.Items[0].Preview[0].Ref.ItemID != expectedPersonItemID {
		t.Fatalf("person search: %d %s", response.Code, response.Body)
	}
	lightweight := f.call(t, owner, http.MethodGet, "/api/media-library/v1/catalog/people?q="+url.QueryEscape("张")+"&preview=0", nil)
	var lightweightPage catalogPersonPage
	if lightweight.Code != http.StatusOK || json.Unmarshal(lightweight.Body.Bytes(), &lightweightPage) != nil || len(lightweightPage.Items) != 1 || len(lightweightPage.Items[0].Preview) != 0 || len(lightweightPage.Items[0].Roles) == 0 || lightweightPage.Items[0].PreviewTitle == "" {
		t.Fatalf("lightweight person search: %d %s", lightweight.Code, lightweight.Body)
	}
	person := page.Items[0]
	if person.Portrait == nil || person.Portrait.Role != "profile" || !strings.Contains(person.Portrait.Endpoint, "/artwork/tmdb_profile_") {
		t.Fatalf("person portrait: %+v", person.Portrait)
	}
	works := f.call(t, owner, http.MethodGet, "/api/media-library/v1/catalog/people/"+person.Ref.PersonID+"/works?libraryId="+libraryID, nil)
	var worksPage catalogCardPage
	if works.Code != http.StatusOK || json.Unmarshal(works.Body.Bytes(), &worksPage) != nil || len(worksPage.Items) != 1 ||
		worksPage.Items[0].Ref.ItemID != expectedPersonItemID {
		t.Fatalf("person works: %d %s", works.Code, works.Body)
	}
	hidden := f.call(t, owner, http.MethodGet, "/api/media-library/v1/catalog/people?q="+url.QueryEscape("隐藏人物"), nil)
	if hidden.Code != http.StatusOK || !strings.Contains(hidden.Body.String(), `"items":[]`) {
		t.Fatalf("NFO person leaked: %d %s", hidden.Code, hidden.Body)
	}
	unseen := f.call(t, f.viewer.ID, http.MethodGet, "/api/media-library/v1/catalog/people?q="+url.QueryEscape("张三"), nil)
	if unseen.Code != http.StatusOK || !strings.Contains(unseen.Body.String(), `"items":[]`) {
		t.Fatalf("unseen person leaked: %d %s", unseen.Code, unseen.Body)
	}
}
