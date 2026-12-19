package fbhttp

import (
	"encoding/json"
	"net/http"
	"testing"
)

func catalogIsolationSessionID(t *testing.T, body []byte) string {
	t.Helper()
	var result testMediaResolution
	if err := json.Unmarshal(body, &result); err != nil || result.SessionID == "" {
		t.Fatalf("missing session: %v", err)
	}
	return result.SessionID
}

func TestGenericPlaybackBookmarkDoesNotOverwriteCinemaTimeline(t *testing.T) {
	f := newMediaAccessFixture(t)
	actor := f.f.owner.ID
	open := f.f.call(t, actor, http.MethodPost, f.base+"/playback-resolutions", map[string]any{
		"editionId": f.variant.EditionID, "variantId": f.variant.VariantID, "bindingId": f.variant.BindingID, "watchProgress": true,
	})
	if open.Code != http.StatusOK {
		t.Fatalf("catalog open: %d %s", open.Code, open.Body)
	}
	session := catalogIsolationSessionID(t, open.Body.Bytes())
	if res := f.f.call(t, actor, http.MethodPost, "/api/media-library/v1/playback-sessions/"+session+"/progress", map[string]any{
		"sequence": 1, "positionMs": 12_000, "durationMs": 120_000,
	}); res.Code != http.StatusOK {
		t.Fatalf("catalog checkpoint: %d %s", res.Code, res.Body)
	}
	before := readContinueRow(t, f, actor)
	if len(before.Continuing) != 1 || before.Continuing[0].PositionMs != 12_000 {
		t.Fatalf("fixture has no native checkpoint: %+v", before.Continuing)
	}
	if res := f.f.call(t, actor, http.MethodPut, "/api/media/playback", map[string]any{
		"path": "/films/film.mp4", "position": 30, "duration": 120,
	}); res.Code != http.StatusOK {
		t.Fatalf("legacy file bookmark: %d %s", res.Code, res.Body)
	}
	var generic playbackResponse
	res := f.f.call(t, actor, http.MethodGet, "/api/media/playback?path=/films/film.mp4", nil)
	if res.Code != http.StatusOK || json.Unmarshal(res.Body.Bytes(), &generic) != nil || !generic.Exists || generic.Position != 30 {
		t.Fatalf("legacy bookmark no longer works: %d %s", res.Code, res.Body)
	}
	after := readContinueRow(t, f, actor)
	if len(after.Continuing) != 1 || after.Continuing[0].Revision != before.Continuing[0].Revision || after.Continuing[0].PositionMs != 12_000 {
		t.Fatalf("path-only request touched native cinema checkpoint: %+v", after.Continuing)
	}
	if foreign := readContinueRow(t, f, f.f.viewer.ID); len(foreign.Continuing) != 0 {
		t.Fatal("the other account inherited a checkpoint")
	}
}
