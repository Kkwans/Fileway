package fbhttp

import (
	"bytes"
	"crypto/rand"
	"crypto/rsa"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strconv"
	"strings"
	"sync/atomic"
	"testing"

	"github.com/Kkwans/nas-file-browser/backend/mediaprovider"
	"github.com/Kkwans/nas-file-browser/backend/ugreen"
)

const (
	testUGreenPrefix = "/api/media-library/v1/ugreen"
	testUGreenItem   = testUGreenPrefix + "/libraries/7/items/99"
)

type progressFixture struct {
	*mediaScanHTTPFixture
	writes, seconds, size           atomic.Int64
	denied, dropResponse, staleRead atomic.Bool
}

func newProgressFixture(t *testing.T, verified bool) *progressFixture {
	t.Helper()
	f := &progressFixture{mediaScanHTTPFixture: newMediaScanHTTPFixture(t)}
	f.seconds.Store(30)
	f.size.Store(100)
	key, err := rsa.GenerateKey(rand.Reader, 1024)
	if err != nil {
		t.Fatal(err)
	}
	public, err := x509.MarshalPKIXPublicKey(&key.PublicKey)
	if err != nil {
		t.Fatal(err)
	}
	server := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var response any
		switch r.URL.Path {
		case "/ugreen/v1/verify/check":
			w.Header().Set("x-rsa-token", base64.StdEncoding.EncodeToString(public))
			return
		case "/ugreen/v1/verify/login":
			response = map[string]string{"token": "fixture"}
		case "/ugreen/v2/video/media_lib/status":
			response = map[string]any{"media_lib_scan_status_arr": []ugreen.Library{{ID: 7, Name: "Shows", CanView: !f.denied.Load()}}}
		case "/ugreen/v1/video/homepage/media_list":
			response = map[string]any{"media_lib_info_list": []ugreen.LibraryPreview{{ID: 7, Name: "Shows"}}}
		case "/ugreen/v2/video/mediaLibSet/poster-wall":
			response = ugreen.PosterWall{IsLastPage: true, Videos: []ugreen.Video{{ID: 99, LibraryID: 7, Type: 2, Name: "Series"}}}
		case "/ugreen/v1/video/details/downloadOriginalFile":
			if r.URL.Query().Get("paths") != "/fixture/b.mkv" {
				t.Error("wrong file")
			}
			w.Header().Set("Content-Type", "video/mp4")
			_, _ = w.Write([]byte("original"))
			return
		case "/ugreen/v1/video/search":
			response = map[string]any{"movies_list": map[string]any{"is_last_page": false, "video_arr": []map[string]any{
				{"video_info": ugreen.Video{ID: 1, Type: 1, Name: "Shared", LibraryID: 7, LocalCount: 1}},
				{"video_info": ugreen.Video{ID: 2, Type: 1, Name: "Shared", LibraryID: 8, LocalCount: 1}},
			}}}
		case "/ugreen/v2/video/details/getTV", "/ugreen/v1/video/details/getMovie":
			data := map[string]any{
				"play_status": ugreen.PlayStatus{CurrentPlayTime: f.seconds.Load(), RecentlyPlayedFilePath: "/fixture/b.mkv"},
			}
			video := ugreen.Video{ID: 99, LibraryID: 7, Type: 2, CategoryID: "tv", Name: "Series"}
			files := []ugreen.FileInformation{
				{FileID: 11, Path: "/fixture/a.mkv", Duration: 180},
				{FileID: 12, Path: "/fixture/b.mkv", Duration: 180, Size: f.size.Load()},
			}
			if strings.HasSuffix(r.URL.Path, "getTV") {
				if r.URL.Query().Get("folder_path") != "ALL" || r.URL.Query().Get("ug_video_info_id") != "99" {
					t.Error("unbound TV query")
				}
				data["tv_info"] = []map[string]any{
					{"ug_television_episode_id": 31, "season": 1, "episode": 1, "file_info": files},
					{"ug_television_episode_id": 32, "season": 2, "episode": 1, "file_info": map[string]any{"file_id": 13, "file_path": "/fixture/c.mkv", "duration": 180}},
				}
			} else {
				video.Type = 1
				data["file_information"] = files
			}
			data["video_info"] = video
			response = data
		case "/ugreen/v1/video/recently_played/create":
			f.writes.Add(1)
			var body struct {
				Recent struct {
					ID        int64   `json:"ug_video_info_id"`
					Library   int64   `json:"media_lib_set_id"`
					EpisodeID int64   `json:"ug_television_episode_id"`
					Episode   int     `json:"episode"`
					Seconds   int64   `json:"current_play_time"`
					Path      string  `json:"recently_played_file_path"`
					Progress  float64 `json:"progress"`
				} `json:"recently_played"`
			}
			if r.Method != http.MethodPost || json.NewDecoder(r.Body).Decode(&body) != nil {
				t.Error("invalid submission")
			}
			p := body.Recent
			if p.ID != 99 || p.Library != 7 || p.EpisodeID != 31 || p.Episode != 1 || p.Path != "/fixture/b.mkv" || p.Progress != float64(p.Seconds)/180 {
				t.Error("incorrect progress target or fraction")
			}
			if !f.staleRead.Load() {
				f.seconds.Store(p.Seconds)
			}
			if f.dropResponse.Load() {
				panic(http.ErrAbortHandler)
			}
		default:
			t.Error("unexpected upstream operation")
			w.WriteHeader(404)
			return
		}
		_ = json.NewEncoder(w).Encode(map[string]any{"code": 200, "data": response})
	}))
	t.Cleanup(server.Close)
	addr, err := url.Parse(server.URL)
	if err != nil {
		t.Fatal(err)
	}
	port, err := strconv.Atoi(addr.Port())
	if err != nil {
		t.Fatal(err)
	}
	f.setAdmin(t, true)
	vault, err := mediaprovider.NewCredentialVault(bytes.Repeat([]byte{14}, 32))
	if err != nil {
		t.Fatal(err)
	}
	f.h.storage.MediaProviderVault = vault
	ciphertext, _, err := vault.Seal(ugreen.PasswordScope, "fixture")
	if err != nil {
		t.Fatal(err)
	}
	config := &ugreen.ConnectionConfig{Host: addr.Hostname(), Port: port, Username: "fixture", PasswordCiphertext: ciphertext, InsecureSkipVerify: true, Revision: 5}
	if verified {
		config.ProgressVerification = &ugreen.ProgressVerification{Revision: 5, Viewer: f.owner.ID}
	}
	if err := f.h.storage.UGreen.Save(config); err != nil {
		t.Fatal(err)
	}
	return f
}

func (f *progressFixture) setAdmin(t *testing.T, enabled bool) {
	t.Helper()
	owner, err := f.h.storage.Users.Get(f.h.server.Root, f.owner.ID)
	if err != nil {
		t.Fatal(err)
	}
	owner.Perm.Admin = enabled
	if err := f.h.storage.Users.Update(owner, "Perm"); err != nil {
		t.Fatal(err)
	}
}

func (f *progressFixture) request(t *testing.T, path string, body any, status int) []byte {
	t.Helper()
	method := http.MethodPost
	if body == nil {
		method = http.MethodGet
	}
	res := f.call(t, f.owner.ID, method, path, body)
	if res.Code != status || strings.Contains(res.Body.String(), "/fixture/") || strings.Contains(res.Body.String(), "127.0.0.1") {
		t.Fatalf("response %d, want %d, or contained upstream details", res.Code, status)
	}
	return res.Body.Bytes()
}

func (f *progressFixture) target(t *testing.T, verified bool) map[string]any {
	t.Helper()
	var view ugreenDetailView
	if err := json.Unmarshal(f.request(t, testUGreenItem+"?type=2", nil, 200), &view); err != nil {
		t.Fatal(err)
	}
	want := f.seconds.Load()
	if verified {
		want *= 1000
	}
	if view.ProgressReadVerified != verified || view.ProgressWrite != verified || view.Progress != want || view.ProgressFileID != 12 ||
		view.Revision != 5 || len(view.Files) != 3 || view.Files[2].Season != 2 || view.Files[2].EpisodeID != 32 || view.Files[1].Version == "" {
		t.Fatal("wrong progress units, capability or episode mapping")
	}
	return map[string]any{"expectedRevision": view.Revision, "fileId": 12, "episodeId": 31, "version": view.Files[1].Version}
}

func (f *progressFixture) open(t *testing.T) string {
	t.Helper()
	var play struct {
		SessionID, URL string
		ProgressWrite  bool
	}
	if err := json.Unmarshal(f.request(t, testUGreenItem+"/playback?type=2", f.target(t, true), 200), &play); err != nil {
		t.Fatal(err)
	}
	if !play.ProgressWrite || play.SessionID == "" || strings.Contains(play.URL, play.SessionID) {
		t.Fatal("invalid progress session")
	}
	return testUGreenPrefix + "/playback-sessions/" + play.SessionID + "/progress"
}

func TestUGreenUnverifiedAndLegacyPlaybackRemainReadOnly(t *testing.T) {
	f := newProgressFixture(t, false)
	modern := f.request(t, testUGreenItem+"/playback?type=2", f.target(t, false), 200)
	legacy := f.request(t, testUGreenItem+"/playback", map[string]int{"fileId": 12}, 200)
	for _, response := range [][]byte{modern, legacy} {
		if !bytes.Contains(response, []byte(`"progressWrite":false`)) || bytes.Contains(response, []byte("sessionId")) || !bytes.Contains(response, []byte("/ugreen/streams/")) {
			t.Fatal("unverified playback was writable or unavailable")
		}
	}
	f.request(t, testUGreenItem+"/playback", map[string]any{"path": "/other"}, 400)
	f.request(t, testUGreenPrefix+"/libraries/8/items/99?type=2", nil, 403)
	if f.writes.Load() != 0 {
		t.Fatal("unexpected write")
	}
}

func TestUGreenProgressReconcilesSecondsAndRejectsStaleCallbacks(t *testing.T) {
	f := newProgressFixture(t, true)
	old := f.open(t)
	path := f.open(t)
	event := map[string]any{"sequence": 1, "positionMs": 90999, "durationMs": 180000}
	f.request(t, old, event, 409)
	f.request(t, path, map[string]int{"sequence": 1, "durationMs": 180000}, 400)
	event["fileId"] = 11
	f.request(t, path, event, 400)
	delete(event, "fileId")
	res := f.request(t, path, event, 200)
	if !bytes.Contains(res, []byte(`"synced":true`)) || !bytes.Contains(res, []byte(`"positionMs":90000`)) || f.seconds.Load() != 90 {
		t.Fatal("did not verify 90-second checkpoint")
	}
	f.target(t, true)
	f.request(t, path, event, 409)
	event["sequence"], event["positionMs"] = 2, 30000
	f.request(t, path, event, 200)
	if f.seconds.Load() != 30 {
		t.Fatal("legitimate backward seek failed")
	}
	event["sequence"], event["positionMs"], event["ended"] = 3, 179900, true
	f.request(t, path, event, 200)
	event["sequence"] = 4
	f.request(t, path, event, 409)
	if f.writes.Load() != 3 || f.seconds.Load() != 180 {
		t.Fatal("stale or duplicate event reached upstream")
	}
}

func TestUGreenUnknownOutcomeNeverReplays(t *testing.T) {
	f := newProgressFixture(t, true)
	event := map[string]int{"sequence": 1, "positionMs": 90000, "durationMs": 180000}
	for _, drop := range []bool{false, true} {
		f.staleRead.Store(!drop)
		f.dropResponse.Store(drop)
		path := f.open(t)
		res := f.request(t, path, event, 409)
		if !bytes.Contains(res, []byte("write_outcome_unknown")) || bytes.Contains(res, []byte(`"retryable":true`)) {
			t.Fatal("ambiguous result presented as successful or retryable")
		}
		f.request(t, path, event, 409)
	}
	if f.writes.Load() != 2 {
		t.Fatal("lost response replayed")
	}
}

func TestUGreenProgressRefusesChangedSourceOrAccess(t *testing.T) {
	f := newProgressFixture(t, true)
	event := map[string]int{"sequence": 1, "positionMs": 90000, "durationMs": 180000}
	body := f.target(t, true)
	body["episodeId"] = 32
	f.request(t, testUGreenItem+"/playback?type=2", body, 400)
	body["episodeId"] = 31
	body["expectedRevision"] = 4
	f.request(t, testUGreenItem+"/playback?type=2", body, 409)
	body["expectedRevision"] = 5
	path := f.open(t)
	f.size.Add(1)
	f.request(t, testUGreenItem+"/playback?type=2", body, 409)
	f.request(t, path, event, 409)
	path = f.open(t)
	f.seconds.Store(60)
	f.request(t, path, event, 409)
	path = f.open(t)
	f.denied.Store(true)
	f.request(t, path, event, 403)
	f.denied.Store(false)
	f.setAdmin(t, false)
	f.request(t, path, event, 403)
	f.setAdmin(t, true)
	updated := f.call(t, f.owner.ID, http.MethodPut, testUGreenPrefix+"/connection", map[string]any{
		"expectedRevision": 5, "host": "127.0.0.1", "port": 1, "username": "fixture",
	})
	if updated.Code != 200 {
		t.Fatalf("could not replace configuration: %d", updated.Code)
	}
	f.request(t, path, event, 409)
	config, err := f.h.storage.UGreen.Get()
	if err != nil || config == nil || config.ProgressVerification != nil || f.writes.Load() != 0 {
		t.Fatal("stale verification or unauthorized write")
	}
}

func TestUGreenVerificationBoundToAccountAndRevision(t *testing.T) {
	f := newProgressFixture(t, true)
	path := f.open(t)
	config, err := f.h.storage.UGreen.Get()
	if err != nil {
		t.Fatal(err)
	}
	for _, proof := range []*ugreen.ProgressVerification{{Revision: 4, Viewer: f.owner.ID}, {Revision: 5, Viewer: f.viewer.ID}, nil} {
		config.ProgressVerification = proof
		if err := f.h.storage.UGreen.Save(config); err != nil {
			t.Fatal(err)
		}
		f.request(t, path, map[string]int{"sequence": 1, "positionMs": 90000, "durationMs": 180000}, 409)
		f.target(t, false)
	}
	if f.writes.Load() != 0 {
		t.Fatal("verification transferred")
	}
}

func TestUGreenSearchPreservesDistinctLibrariesOnRequest(t *testing.T) {
	f := newProgressFixture(t, false)
	for suffix, want := range map[string]int{"": 1, "&preserveLibraries=true": 2} {
		var result struct {
			Revision int64
			HasMore  bool
			Movies   []ugreenVideoView
		}
		if err := json.Unmarshal(f.request(t, testUGreenPrefix+"/search?q=Shared"+suffix, nil, 200), &result); err != nil {
			t.Fatal(err)
		}
		if result.Revision != 5 || !result.HasMore || len(result.Movies) != want {
			t.Fatal("missing source identity or continuation")
		}
	}
}

func TestUGreenReadOnlyRenewalRevalidatesAndCloses(t *testing.T) {
	f := newProgressFixture(t, false)
	open := func() string {
		var play struct {
			ugreenAdmission
			URL           string
			ProgressWrite bool
		}
		if err := json.Unmarshal(f.request(t, testUGreenItem+"/playback?type=2", f.target(t, false), 200), &play); err != nil {
			t.Fatal(err)
		}
		if play.Generation != 1 || play.RenewAfter == nil || play.ProgressWrite || play.LeaseID == "" {
			t.Fatal("expected renewable read-only lease")
		}
		return play.URL
	}
	path := open()
	request := map[string]any{"operationId": "renew", "expectedLeaseGeneration": 1}
	first := f.request(t, path+"/renew", request, 200)
	if !bytes.Equal(first, f.request(t, path+"/renew", request, 200)) || !bytes.Contains(first, []byte(`"leaseGeneration":2`)) {
		t.Fatal("renew was not idempotent")
	}
	request["operationId"] = "different"
	f.request(t, path+"/renew", request, 409)
	if string(f.request(t, path, nil, 200)) != "original" {
		t.Fatal("original stream failed")
	}
	if f.call(t, f.owner.ID, http.MethodDelete, path, nil).Code != 204 {
		t.Fatal("close failed")
	}
	f.request(t, path, nil, 404)
	f.request(t, path+"/renew", request, 409)
	path = open()
	f.size.Add(1)
	f.request(t, path+"/renew", request, 409)
	f.request(t, path, nil, 409)
	if f.writes.Load() != 0 {
		t.Fatal("renew wrote progress")
	}
}
