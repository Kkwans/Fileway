package ugreen

import (
	"context"
	"io"
	"net/http"
	"strings"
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

type inspectStreamTransport struct{ t *testing.T }

func (tr inspectStreamTransport) RoundTrip(r *http.Request) (*http.Response, error) {
	_, bounded := r.Context().Deadline()
	if bounded == strings.HasSuffix(r.URL.Path, "downloadOriginalFile") {
		tr.t.Error("expected a client deadline for images only")
	}
	return &http.Response{StatusCode: 200, Body: http.NoBody, Header: http.Header{}}, nil
}

func TestOnlyOriginalStreamEscapesResponseBodyTimeout(t *testing.T) {
	client, err := New(Config{Host: "localhost", Username: "fixture", Password: "fixture", Timeout: 15 * time.Second})
	if err != nil {
		t.Fatal(err)
	}
	if transport := client.http.Transport.(*http.Transport); transport.ResponseHeaderTimeout != 15*time.Second || transport.TLSHandshakeTimeout <= 0 {
		t.Fatal("missing response header or handshake timeout")
	}
	client.http.Transport = inspectStreamTransport{t}
	client.token, client.tokenAt = "fixture", time.Now()
	video, err := client.OriginalFile(context.Background(), "/fixture", 7, 3, "")
	if err != nil {
		t.Fatal(err)
	}
	_ = video.Body.Close()
	image, err := client.Image(context.Background(), "/fixture", 7, 1)
	if err != nil {
		t.Fatal(err)
	}
	_ = image.Body.Close()
}

func TestOriginalStreamRejectsMetadataEnvelope(t *testing.T) {
	cfg := testConfig(t, http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"code":200,"data":{"url":"https://fixture.invalid/media"}}`))
	}))
	client, err := New(cfg)
	if err != nil {
		t.Fatal(err)
	}
	client.token, client.tokenAt = "fixture", time.Now()
	if response, err := client.OriginalFile(t.Context(), "/fixture", 7, 3, ""); response != nil || err == nil {
		t.Fatal("unexpected upstream receipt passed as media")
	}
}
