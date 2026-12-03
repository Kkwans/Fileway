package fbhttp

import (
	"encoding/json"
	"fmt"
	"net/http"
	"testing"

	"github.com/Kkwans/nas-file-browser/backend/rules"
)

func TestSeriesFilenameFieldsRequireTheirVisibleEvidence(t *testing.T) {
	f := newMediaScanHTTPFixture(t)
	for name, body := range map[string]string{
		"Example (2020)/Example.S01E01.mkv": "early one",
		"Example (2020)/Example.S01E02.mkv": "early two",
		"Example (2023)/Example.S02E01.mkv": "later one",
		"Example (2023)/Example.S02E02.mkv": "later two",
	} {
		catalogFixtureWrite(t, f, name, body)
	}
	library, source := f.libraryAndSource(t)
	scanFixtureLibrary(t, f, library, source, "series-filename-provenance")
	path := "/api/media-library/v1/catalog/items?structureKind=series&sort=released&limit=20"
	initial := snapshotPage(t, f, f.owner.ID, path)
	if len(initial.Items) != 1 || initial.Items[0].Year == nil || *initial.Items[0].Year != 2020 {
		t.Fatalf("fixture did not aggregate the earlier year: %+v", initial.Items)
	}
	owner, err := f.h.storage.Users.Get(f.h.server.Root, f.owner.ID)
	if err != nil {
		t.Fatal(err)
	}
	owner.Rules = []rules.Rule{{Path: "/films/Example (2020)", Allow: false}}
	if err = f.h.storage.Users.Update(owner, "Rules"); err != nil {
		t.Fatal(err)
	}
	visible := snapshotPage(t, f, f.owner.ID, path)
	if len(visible.Items) != 1 || visible.Items[0].Year != nil || visible.Items[0].Title != "Example" {
		t.Fatalf("hidden directory affected visible series: %+v", visible.Items)
	}
	detailURL := fmt.Sprintf("/api/media-library/v1/libraries/%s/items/%s", library.ID, visible.Items[0].Ref.ItemID)
	response := f.call(t, f.owner.ID, http.MethodGet, detailURL, nil)
	var detail mediaItemDetail
	if response.Code != http.StatusOK || json.Unmarshal(response.Body.Bytes(), &detail) != nil {
		t.Fatalf("series detail: %d %s", response.Code, response.Body)
	}
	if field, ok := detail.Fields["year"]; ok && len(field.Values) > 0 {
		t.Fatalf("hidden directory year appeared in detail: %+v", field)
	}
	filtered := snapshotPage(t, f, f.owner.ID, "/api/media-library/v1/catalog/items?structureKind=series&yearTo=2020&sort=title")
	if len(filtered.Items) != 0 {
		t.Fatal("hidden directory year changed a visible filter")
	}
}
