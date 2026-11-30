package fbhttp

import (
	"encoding/json"
	"net/http"
	"strings"
	"testing"
)

func TestMediaDownloadDeviceRoutes(t *testing.T) {
	const item = "/api/media-library/v1/libraries/lib/items/movie"
	for _, route := range []struct {
		method string
		path   string
	}{
		{http.MethodPost, item + "/download-resolutions"},
		{http.MethodPost, item + "/download-plan"},
		{http.MethodGet, item + "/download-progress"},
		{http.MethodPut, item + "/download-progress"},
	} {
		if !deviceMediaRoute(route.method, route.path, 7) {
			t.Errorf("device download route not permitted: %s %s", route.method, route.path)
		}
	}
	for _, route := range []struct {
		method string
		path   string
	}{
		{http.MethodGet, item + "/download-plan"},
		{http.MethodDelete, item + "/download-plan"},
		{http.MethodPost, item + "/download-progress"},
		{http.MethodDelete, item + "/download-progress"},
		{http.MethodPost, item + "/download-progress/extra"},
	} {
		if deviceMediaRoute(route.method, route.path, 7) {
			t.Errorf("device download mutation unexpectedly permitted: %s %s", route.method, route.path)
		}
	}
}

func TestMediaDownloadResolutionRequiresPermissionAndReturnsVersion(t *testing.T) {
	f := newMediaAccessFixture(t)
	endpoint := f.base + "/download-resolutions"
	body := map[string]any{"editionId": f.variant.EditionID, "variantId": f.variant.VariantID, "bindingId": f.variant.BindingID}

	denied := f.f.call(t, f.f.viewer.ID, http.MethodPost, endpoint, body)
	if denied.Code != http.StatusForbidden {
		t.Fatalf("download without permission: %d %s", denied.Code, denied.Body)
	}
	progressQuery := "?editionId=" + f.variant.EditionID + "&variantId=" + f.variant.VariantID + "&bindingId=" + f.variant.BindingID
	progressEndpoint := f.base + "/download-progress" + progressQuery
	if progressDenied := f.f.call(t, f.f.viewer.ID, http.MethodGet, progressEndpoint, nil); progressDenied.Code != http.StatusForbidden {
		t.Fatalf("progress without permission: %d %s", progressDenied.Code, progressDenied.Body)
	}

	viewer, err := f.f.h.storage.Users.Get(f.f.h.server.Root, f.f.viewer.ID)
	if err != nil {
		t.Fatal(err)
	}
	viewer.Perm.Download = true
	if err := f.f.h.storage.Users.Update(viewer, "Perm"); err != nil {
		t.Fatal(err)
	}

	response := f.f.call(t, f.f.viewer.ID, http.MethodPost, endpoint, body)
	var result struct {
		SessionID     string `json:"sessionId"`
		LeaseID       string `json:"leaseId"`
		URL           string `json:"url"`
		Endpoint      string `json:"endpoint"`
		DisplayName   string `json:"displayName"`
		ContentType   string `json:"contentType"`
		Size          int64  `json:"size"`
		Modified      string `json:"modified"`
		Identity      string `json:"identity"`
		FileRevision  int64  `json:"fileRevision"`
		IdentityEpoch int64  `json:"identityEpoch"`
		SourceFileID  string `json:"sourceFileId"`
	}
	if response.Code != http.StatusOK || json.Unmarshal(response.Body.Bytes(), &result) != nil {
		t.Fatalf("download resolution: %d %s", response.Code, response.Body)
	}
	if result.SessionID == "" || result.LeaseID == "" || result.URL == "" || result.Endpoint == "" ||
		result.DisplayName == "" || result.ContentType == "" || result.Size != int64(len(f.video)) ||
		result.Modified == "" || !strings.HasPrefix(result.Identity, "v1:") || result.SourceFileID == "" {
		t.Fatalf("download resolution fields: %+v", result)
	}
	if strings.Contains(response.Body.String(), "/films/") || strings.Contains(response.Body.String(), "configurationRef") {
		t.Fatalf("private source leaked: %s", response.Body)
	}
	partial := f.request(t, f.f.viewer.ID, http.MethodGet, result.URL, map[string]string{"Range": "bytes=2-5"})
	if partial.Code != http.StatusPartialContent || partial.Body.String() != string(f.video[2:6]) {
		t.Fatalf("download range: %d %q", partial.Code, partial.Body.String())
	}
	before := f.f.call(t, f.f.viewer.ID, http.MethodGet, progressEndpoint, nil)
	var initial struct {
		Identity   string `json:"identity"`
		PositionMs int64  `json:"positionMs"`
		DurationMs int64  `json:"durationMs"`
		UpdatedAt  int64  `json:"updatedAt"`
		Exists     bool   `json:"exists"`
	}
	if before.Code != http.StatusOK || json.Unmarshal(before.Body.Bytes(), &initial) != nil || initial.Identity != result.Identity || initial.Exists {
		t.Fatalf("initial download progress: %d %s", before.Code, before.Body)
	}
	put := f.f.call(t, f.f.viewer.ID, http.MethodPut, progressEndpoint, map[string]any{
		"identity": result.Identity, "positionMs": 1500, "durationMs": 10_000,
	})
	if put.Code != http.StatusOK {
		t.Fatalf("save download progress: %d %s", put.Code, put.Body)
	}
	after := f.f.call(t, f.f.viewer.ID, http.MethodGet, progressEndpoint, nil)
	if after.Code != http.StatusOK || !strings.Contains(after.Body.String(), `"positionMs":1500`) || !strings.Contains(after.Body.String(), `"exists":true`) {
		t.Fatalf("saved download progress: %d %s", after.Code, after.Body)
	}
	conflict := f.f.call(t, f.f.viewer.ID, http.MethodPut, progressEndpoint, map[string]any{
		"identity": "v1:replacement", "positionMs": 2000, "durationMs": 10_000,
	})
	if conflict.Code != http.StatusConflict {
		t.Fatalf("changed download identity accepted: %d %s", conflict.Code, conflict.Body)
	}
	if closed := f.f.call(t, f.f.viewer.ID, http.MethodDelete, "/api/media-library/v1/playback-sessions/"+result.SessionID, nil); closed.Code != http.StatusNoContent {
		t.Fatalf("close download session: %d %s", closed.Code, closed.Body)
	}
}
