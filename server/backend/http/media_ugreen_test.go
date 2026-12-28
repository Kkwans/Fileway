package fbhttp

import (
	"bytes"
	"net/http"
	"strings"
	"testing"
	"time"

	"github.com/Kkwans/nas-file-browser/backend/mediametadata"
	"github.com/Kkwans/nas-file-browser/backend/mediaprovider"
	"github.com/Kkwans/nas-file-browser/backend/ugreen"
)

func TestUGreenSearchDeduplicatesAndPrefersLocalCopy(t *testing.T) {
	videos := []ugreen.Video{
		{ID: 2111, TMDBID: 44162, Type: 1, Name: "蓝风筝", Year: 1994, LibraryID: 7, LocalCount: 0},
		{ID: 2109, TMDBID: 44162, Type: 1, Name: "蓝风筝", Year: 1994, LibraryID: 1, LocalCount: 1},
		{ID: 3001, Type: 1, Name: "无名", Year: 2024, LibraryID: 1, LocalCount: 1},
		{ID: 3002, Type: 1, Name: "无名", Year: 2024, LibraryID: 7, LocalCount: 0},
		{ID: 4001, TMDBID: 10, Type: 1, Name: "同名", Year: 2024, LibraryID: 1, LocalCount: 1},
		{ID: 4002, TMDBID: 20, Type: 1, Name: "同名", Year: 2024, LibraryID: 1, LocalCount: 1},
	}
	got := uniqueUGreenSearchVideos(videos)
	if len(got) != 4 || got[0].ID != 2109 || got[1].ID != 3001 || got[2].ID != 4001 || got[3].ID != 4002 {
		t.Fatalf("unexpected deduplicated videos: %#v", got)
	}
}

func TestUGreenDetailBindsProgressToPlayedFile(t *testing.T) {
	service := &ugreenService{}
	view := service.ugreenDetail(ugreen.MovieDetail{
		Files:      []ugreen.FileInformation{{FileID: 1, Path: "/volume1/a.mkv"}, {FileID: 2, Path: "/volume1/b.mkv"}},
		PlayStatus: ugreen.PlayStatus{CurrentPlayTime: 1200, RecentlyPlayedFilePath: "/volume1/b.mkv"},
	})
	if view.ProgressFileID != 2 || view.Progress != 1200 {
		t.Fatalf("progress bound to wrong file: %#v", view)
	}
	view = service.ugreenDetail(ugreen.MovieDetail{
		Files:      []ugreen.FileInformation{{FileID: 3, Path: "/volume1/c.mkv"}},
		PlayStatus: ugreen.PlayStatus{CurrentPlayTime: 800},
	})
	if view.ProgressFileID != 3 {
		t.Fatalf("single-file progress was not bound: %#v", view)
	}
	for _, files := range [][]ugreen.FileInformation{
		{{FileID: 3, Path: "/other"}},
		{{FileID: 3, Path: "/played"}, {FileID: 4, Path: "/played"}},
		{{FileID: 3, Path: "/played"}, {FileID: 3, Path: "/other"}},
	} {
		view = service.ugreenDetail(ugreen.MovieDetail{
			Files: files, PlayStatus: ugreen.PlayStatus{CurrentPlayTime: 800, RecentlyPlayedFilePath: "/played"},
		})
		if view.ProgressFileID != 0 {
			t.Fatal("ambiguous or missing version inherited progress")
		}
	}
}

func TestUGreenBrowseRequiresAdministrator(t *testing.T) {
	fixture := newMediaScanHTTPFixture(t)
	response := fixture.call(t, fixture.viewer.ID, http.MethodGet, "/api/media-library/v1/ugreen/libraries", nil)
	if response.Code != http.StatusForbidden || !strings.Contains(response.Body.String(), `"code":"forbidden"`) {
		t.Fatalf("non-admin accessed GreenLink libraries: %d %s", response.Code, response.Body)
	}
}

func TestUGreenPlaybackLeaseIsBoundToViewerAndDevice(t *testing.T) {
	service := &ugreenService{}
	lease, _, err := service.createPlayback(ugreenPlayback{Viewer: 7, Device: "device-a", Path: "/volume1/private.mkv", VideoID: 9, LibraryID: 3})
	if err != nil {
		t.Fatal(err)
	}
	if _, ok := service.playback(lease, 7, "device-a"); !ok {
		t.Fatal("owner could not use lease")
	}
	if _, ok := service.playback(lease, 8, "device-a"); ok {
		t.Fatal("another viewer used lease")
	}
	if _, ok := service.playback(lease, 7, "device-b"); ok {
		t.Fatal("another device used lease")
	}
	if _, ok := service.playback(lease, 7, "device-a"); !ok {
		t.Fatal("rejected access revoked the valid owner's lease")
	}
	service.mu.Lock()
	value := service.playbacks[lease]
	value.ExpiresAt = time.Now().Add(-time.Second)
	service.playbacks[lease] = value
	service.mu.Unlock()
	if _, ok := service.playback(lease, 7, "device-a"); ok {
		t.Fatal("expired lease remained valid")
	}
}

func TestUGREENArtworkReferenceDoesNotExposePath(t *testing.T) {
	service := &ugreenService{}
	view := service.artworkView("https://nas.example/private/poster.webp", 9)
	if view == nil || strings.Contains(view.ID, "poster") || strings.Contains(view.URL, "nas.example") {
		t.Fatalf("artwork reference leaked source: %#v", view)
	}
	stored, ok := service.artwork(view.ID)
	if !ok || stored.Path != "https://nas.example/private/poster.webp" {
		t.Fatal("artwork reference did not resolve")
	}
}

func TestUGreenImageTypeDetectsWebP(t *testing.T) {
	raw := append([]byte("RIFF"), make([]byte, 4)...)
	raw = append(raw, []byte("WEBP")...)
	if got := ugreenImageType(raw); got != "image/webp" {
		t.Fatalf("unexpected type: %s", got)
	}
}

func TestUGreenConnectionStoresOnlySealedCredential(t *testing.T) {
	fixture := newMediaScanHTTPFixture(t)
	owner, err := fixture.h.storage.Users.Get(fixture.h.server.Root, fixture.owner.ID)
	if err != nil {
		t.Fatal(err)
	}
	owner.Perm.Admin = true
	if err := fixture.h.storage.Users.Update(owner, "Perm"); err != nil {
		t.Fatal(err)
	}
	vault, err := mediaprovider.NewCredentialVault(bytes.Repeat([]byte{73}, 32))
	if err != nil {
		t.Fatal(err)
	}
	fixture.h.storage.MediaProviderVault = vault
	path := "/api/media-library/v1/ugreen/connection"
	response := fixture.call(t, fixture.owner.ID, http.MethodPut, path, map[string]any{
		"host": "192.0.2.10", "port": 9443, "username": "reader", "password": "fixture-password", "insecureSkipVerify": true,
	})
	if response.Code != http.StatusOK || strings.Contains(response.Body.String(), "fixture-password") || strings.Contains(response.Body.String(), "passwordCiphertext") {
		t.Fatalf("create leaked credential: %d %s", response.Code, response.Body)
	}
	stored, err := fixture.h.storage.UGreen.Get()
	if err != nil || stored == nil || len(stored.PasswordCiphertext) == 0 || stored.Revision != 1 {
		t.Fatalf("config not stored: %#v %v", stored, err)
	}
	if strings.Contains(string(stored.PasswordCiphertext), "fixture-password") {
		t.Fatal("password stored in plaintext")
	}
	read := fixture.call(t, fixture.owner.ID, http.MethodGet, path, nil)
	if read.Code != http.StatusOK || !strings.Contains(read.Body.String(), `"configured":true`) || strings.Contains(read.Body.String(), "fixture-password") {
		t.Fatalf("read leaked credential: %d %s", read.Code, read.Body)
	}
	forbidden := fixture.call(t, fixture.viewer.ID, http.MethodGet, path, nil)
	if forbidden.Code != http.StatusForbidden {
		t.Fatalf("viewer read config: %d %s", forbidden.Code, forbidden.Body)
	}
	if !deviceMediaRoute(http.MethodGet, path, fixture.owner.ID) || !deviceMediaRoute(http.MethodPut, path, fixture.owner.ID) {
		t.Fatal("admin device session route allowlist missing ugreen connection")
	}
	if !deviceMediaRoute(http.MethodGet, "/api/media-library/v1/ugreen/libraries", fixture.owner.ID) {
		t.Fatal("admin device session route allowlist missing ugreen libraries")
	}
}

func TestOrderedTMDBCreditPositionsPreservesOriginalIndex(t *testing.T) {
	credits := []mediametadata.Credit{
		{Kind: "actor"},
		{Kind: "actor"},
		{Kind: "writer"},
		{Kind: "director"},
		{Kind: "crew"},
	}
	got := orderedTMDBCreditPositions(credits)
	want := []int{3, 0, 1, 2, 4}
	if len(got) != len(want) {
		t.Fatalf("len=%d want %d (%v)", len(got), len(want), got)
	}
	for i := range want {
		if got[i] != want[i] {
			t.Fatalf("ordered[%d]=%d want %d (%v)", i, got[i], want[i], got)
		}
	}
}
