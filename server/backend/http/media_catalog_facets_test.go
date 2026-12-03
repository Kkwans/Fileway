package fbhttp

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"testing"
)

func TestCatalogFacetsReportsSnapshotCapacityReason(t *testing.T) {
	f := newMediaScanHTTPFixture(t)
	settings, err := f.h.storage.Settings.Get()
	if err != nil {
		t.Fatal(err)
	}
	owner, err := f.h.storage.Users.Get(f.h.server.Root, f.owner.ID)
	if err != nil {
		t.Fatal(err)
	}
	d := &data{store: f.h.storage, server: f.h.server, settings: settings, user: owner}
	scope, err := beginCatalogSnapshot(t.Context(), d, "")
	if err != nil {
		t.Fatal(err)
	}
	path := "/api/media-library/v1/catalog/facets?sort=title"
	req, err := parseBrowseRequest(httptest.NewRequest(http.MethodGet, path, nil))
	if err != nil {
		t.Fatal(err)
	}
	query := "facets:" + browseQuery(req)
	state, err := newCatalogQuerySnapshot(t.Context(), newCatalogView(d), scope, query, true)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { removeCatalogQuerySnapshot(state.id) })
	state.cards = make([]catalogCard, maxCatalogSnapshotCards+1)
	cursor, err := newCatalogCursor(d, scope, query, "")
	if err != nil {
		t.Fatal(err)
	}
	cursor.SnapshotID = state.id
	token, err := encodeCatalogCursor(settings.Key, cursor)
	if err != nil {
		t.Fatal(err)
	}
	response := f.call(t, f.owner.ID, http.MethodGet, path+"&cursor="+url.QueryEscape(token), nil)
	var result catalogFacets
	if response.Code != http.StatusOK || json.Unmarshal(response.Body.Bytes(), &result) != nil ||
		result.PageState != "deferred" || result.StateReason != "snapshot_capacity_exceeded" || result.HasMore {
		t.Fatalf("capacity reason: %d %s", response.Code, response.Body)
	}
}
