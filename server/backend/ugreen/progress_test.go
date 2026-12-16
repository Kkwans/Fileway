package ugreen

import (
	"encoding/json"
	"net/http"
	"sync/atomic"
	"testing"
	"time"
)

func TestReportSecondsNeverFollowsOrRetriesWrite(t *testing.T) {
	for _, mode := range []string{"redirect", "expired", "missing-code"} {
		t.Run(mode, func(t *testing.T) {
			var count atomic.Int32
			cfg := testConfig(t, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				count.Add(1)
				switch mode {
				case "redirect":
					http.Redirect(w, r, "/unexpected", http.StatusTemporaryRedirect)
				case "expired":
					_ = json.NewEncoder(w).Encode(map[string]int{"code": 1024})
				default:
					_, _ = w.Write([]byte("{}"))
				}
			}))
			client, err := New(cfg)
			if err != nil {
				t.Fatal(err)
			}
			client.token, client.tokenAt = "fixture", time.Now()
			video := Video{Type: 1, CategoryID: "movie", LibraryID: 7, ID: 9}
			file := FileInformation{FileID: 2, Duration: 180, Path: "/fixture/movie"}
			if err := client.ReportSeconds(t.Context(), video, file, 30); err == nil || count.Load() != 1 {
				t.Fatal("unconfirmed write succeeded or replayed")
			}
		})
	}
}

func TestPlayStatusDistinguishesMissingTimeFromZero(t *testing.T) {
	var status PlayStatus
	for _, raw := range []string{`{"current_play_time":0}`, `{"current_play_time":null}`, "{}"} {
		if err := json.Unmarshal([]byte(raw), &status); err != nil || status.HasCurrentPlayTime != (raw == `{"current_play_time":0}`) {
			t.Fatal("missing position defaulted to a confirmed zero")
		}
	}
}
