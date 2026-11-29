package ugreen

import (
	"context"
	"io"
	"net/http"
	"testing"
	"time"
)

func TestOriginalFilePreservesRangeAndMediaType(t *testing.T) {
	cfg := testConfig(t, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/ugreen/v1/video/details/downloadOriginalFile" || r.URL.Query().Get("token") != "stream-token" {
			t.Errorf("unexpected stream request")
			w.WriteHeader(http.StatusBadRequest)
			return
		}
		if r.Header.Get("Range") != "bytes=10-19" {
			t.Errorf("range header missing")
			w.WriteHeader(http.StatusBadRequest)
			return
		}
		w.Header().Set("Content-Type", "video/x-matroska")
		w.Header().Set("Content-Range", "bytes 10-19/100")
		w.WriteHeader(http.StatusPartialContent)
		_, _ = w.Write([]byte("0123456789"))
	}))
	client, err := New(cfg)
	if err != nil {
		t.Fatal(err)
	}
	client.token = "stream-token"
	client.tokenAt = time.Now()
	response, err := client.OriginalFile(context.Background(), "/volume1/example.mkv", 9, 3, "bytes=10-19")
	if err != nil {
		t.Fatal(err)
	}
	defer response.Body.Close()
	body, err := io.ReadAll(response.Body)
	if err != nil {
		t.Fatal(err)
	}
	if response.StatusCode != http.StatusPartialContent || response.Header.Get("Content-Type") != "video/x-matroska" || string(body) != "0123456789" {
		t.Fatalf("unexpected stream response")
	}
}
