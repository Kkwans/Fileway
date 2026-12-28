package fbhttp

import (
	"io"
	"net/http"
	"strconv"
	"time"
)

const (
	defaultSpeedtestDownloadBytes int64 = 32 << 20
	minSpeedtestDownloadBytes     int64 = 64 << 10
	maxSpeedtestDownloadBytes     int64 = 128 << 20
	maxSpeedtestUploadBytes       int64 = 64 << 20
	speedtestChunkSize                  = 64 << 10
)

var speedtestChunk = func() []byte {
	buf := make([]byte, speedtestChunkSize)
	for i := range buf {
		buf[i] = byte(0x5A ^ (i & 0xFF))
	}
	return buf
}()

var networkSpeedtestPingHandler = withUser(serveNetworkSpeedtestPing)
var networkSpeedtestDownloadHandler = withUser(serveNetworkSpeedtestDownload)
var networkSpeedtestUploadHandler = withUser(serveNetworkSpeedtestUpload)

func serveNetworkSpeedtestPing(w http.ResponseWriter, r *http.Request, _ *data) (int, error) {
	w.Header().Set("Cache-Control", "no-store")
	return renderJSON(w, r, struct {
		OK           bool  `json:"ok"`
		ServerTimeMs int64 `json:"serverTimeMs"`
	}{
		OK:           true,
		ServerTimeMs: time.Now().UnixMilli(),
	})
}

func serveNetworkSpeedtestDownload(w http.ResponseWriter, r *http.Request, _ *data) (int, error) {
	total := defaultSpeedtestDownloadBytes
	if raw := r.URL.Query().Get("bytes"); raw != "" {
		parsed, err := strconv.ParseInt(raw, 10, 64)
		if err != nil {
			return http.StatusBadRequest, err
		}
		if parsed < minSpeedtestDownloadBytes {
			parsed = minSpeedtestDownloadBytes
		} else if parsed > maxSpeedtestDownloadBytes {
			parsed = maxSpeedtestDownloadBytes
		}
		total = parsed
	}
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("Content-Type", "application/octet-stream")
	w.Header().Set("Content-Length", strconv.FormatInt(total, 10))
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.WriteHeader(http.StatusOK)

	remaining := total
	ctx := r.Context()
	for remaining > 0 {
		select {
		case <-ctx.Done():
			return 0, nil
		default:
		}
		toWrite := int64(len(speedtestChunk))
		if remaining < toWrite {
			toWrite = remaining
		}
		n, err := w.Write(speedtestChunk[:toWrite])
		remaining -= int64(n)
		if err != nil {
			return 0, nil
		}
	}
	return 0, nil
}

func serveNetworkSpeedtestUpload(w http.ResponseWriter, r *http.Request, _ *data) (int, error) {
	w.Header().Set("Cache-Control", "no-store")
	start := time.Now()
	n, err := io.Copy(io.Discard, io.LimitReader(r.Body, maxSpeedtestUploadBytes))
	if err != nil && r.Context().Err() == nil {
		return http.StatusBadRequest, err
	}
	return renderJSON(w, r, struct {
		ReceivedBytes int64 `json:"receivedBytes"`
		ElapsedMs     int64 `json:"elapsedMs"`
	}{
		ReceivedBytes: n,
		ElapsedMs:     time.Since(start).Milliseconds(),
	})
}
