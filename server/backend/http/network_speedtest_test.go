package fbhttp

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"

	"github.com/Kkwans/nas-file-browser/backend/users"
)

func TestNetworkSpeedtestEndpoints(t *testing.T) {
	authed := &data{user: &users.User{ID: 1, Username: "tester"}}

	t.Run("wrapped ping requires auth", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodGet, "/api/network/speedtest/ping", nil)
		rec := httptest.NewRecorder()
		status, _ := networkSpeedtestPingHandler(rec, req, &data{})
		if status != http.StatusUnauthorized {
			t.Fatalf("expected 401, got status=%d", status)
		}
	})

	t.Run("ping returns ok and serverTimeMs", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodGet, "/api/network/speedtest/ping", nil)
		rec := httptest.NewRecorder()
		status, err := serveNetworkSpeedtestPing(rec, req, authed)
		if err != nil || status != 0 || rec.Code != http.StatusOK {
			t.Fatalf("ping failed: status=%d code=%d err=%v", status, rec.Code, err)
		}
		if rec.Header().Get("Cache-Control") != "no-store" {
			t.Fatalf("missing no-store header")
		}
		var payload struct {
			OK           bool  `json:"ok"`
			ServerTimeMs int64 `json:"serverTimeMs"`
		}
		if err := json.Unmarshal(rec.Body.Bytes(), &payload); err != nil {
			t.Fatalf("invalid json: %v", err)
		}
		if !payload.OK || payload.ServerTimeMs <= 0 {
			t.Fatalf("unexpected ping payload: %+v", payload)
		}
	})

	t.Run("download clamps minimum and streams exact bytes", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodGet, "/api/network/speedtest/download?bytes=1024", nil)
		rec := httptest.NewRecorder()
		status, err := serveNetworkSpeedtestDownload(rec, req, authed)
		if err != nil || status != 0 {
			t.Fatalf("download failed: status=%d err=%v", status, err)
		}
		if int64(rec.Body.Len()) != minSpeedtestDownloadBytes {
			t.Fatalf("expected clamped %d bytes, got %d", minSpeedtestDownloadBytes, rec.Body.Len())
		}

		req2 := httptest.NewRequest(http.MethodGet, "/api/network/speedtest/download?bytes=131072", nil)
		rec2 := httptest.NewRecorder()
		status2, err2 := serveNetworkSpeedtestDownload(rec2, req2, authed)
		if err2 != nil || status2 != 0 {
			t.Fatalf("download 131072 failed: status=%d err=%v", status2, err2)
		}
		if rec2.Body.Len() != 131072 {
			t.Fatalf("expected 131072 bytes, got %d", rec2.Body.Len())
		}
	})

	t.Run("upload discards body and reports exact byte count", func(t *testing.T) {
		payload := bytes.Repeat([]byte("A"), 256<<10)
		req := httptest.NewRequest(http.MethodPost, "/api/network/speedtest/upload", bytes.NewReader(payload))
		rec := httptest.NewRecorder()
		status, err := serveNetworkSpeedtestUpload(rec, req, authed)
		if err != nil || status != 0 || rec.Code != http.StatusOK {
			t.Fatalf("upload failed: status=%d code=%d err=%v", status, rec.Code, err)
		}
		var body struct {
			ReceivedBytes int64 `json:"receivedBytes"`
			ElapsedMs     int64 `json:"elapsedMs"`
		}
		if err := json.Unmarshal(rec.Body.Bytes(), &body); err != nil {
			t.Fatalf("invalid json: %v", err)
		}
		if body.ReceivedBytes != int64(len(payload)) {
			t.Fatalf("expected %d receivedBytes, got %d", len(payload), body.ReceivedBytes)
		}
	})
}
