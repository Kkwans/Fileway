package transport

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

func TestDirectoryListingRetainsSelectedTransportAndCancellation(t *testing.T) {
	const path = "/api/resources/%FF/%D6%D0%2B%23%3F%252F"
	entered := make(chan struct{})
	server := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("X-Auth") != "owned-token" || r.Method != http.MethodGet || r.ContentLength != 0 {
			t.Error("directory request lost session or sent a body")
		}
		if r.URL.Path == "/nas/api/resources/wait" {
			close(entered)
			<-r.Context().Done()
			return
		}
		if r.URL.RequestURI() != "/nas"+path {
			t.Errorf("wire path changed: %q", r.URL.RequestURI())
		}
		select {
		case <-r.Context().Done():
		case <-time.After(25 * time.Millisecond):
			w.Write([]byte(`{"items":[]}`))
		}
	}))
	defer server.Close()
	client := server.Client()
	selected := client.Transport.(*http.Transport)
	selected.ResponseHeaderTimeout = time.Millisecond
	b, err := New()
	if err != nil {
		t.Fatal(err)
	}
	defer b.Close()
	id, err := b.Open(server.URL+"/nas", "owned-token", client)
	if err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	response, err := b.RequestDirectory(ctx, id, path)
	if err != nil || response.Status != http.StatusOK || response.Body != `{"items":[]}` {
		t.Fatalf("directory request failed: %#v %v", response, err)
	}
	if selected.ResponseHeaderTimeout != time.Millisecond || selected.DisableKeepAlives {
		t.Fatal("directory request mutated the selected transport")
	}
	if _, err := b.Request(ctx, id, http.MethodGet, path, nil); err == nil || err.Error() != "cannot connect to service" {
		t.Fatalf("ordinary request lost its original header timeout: %v", err)
	}
	finished := make(chan error, 1)
	go func() {
		_, err := b.RequestDirectory(ctx, id, "/api/resources/wait")
		finished <- err
	}()
	select {
	case <-entered:
		cancel()
	case <-ctx.Done():
		t.Fatal("directory request never reached server")
	}
	select {
	case err := <-finished:
		if !errors.Is(err, context.Canceled) {
			t.Fatalf("directory cancellation returned %v", err)
		}
	case <-time.After(time.Second):
		t.Fatal("directory request ignored cancellation")
	}
}

func TestOnlyExplicitResourceChecksumUsesLongDeadline(t *testing.T) {
	for _, endpoint := range []string{"/api/resources/owned?checksum=sha256", "/api/resources/%FF?checksum=md5"} {
		if RequestTimeout("GET", endpoint) != 15*time.Minute {
			t.Fatal(endpoint)
		}
	}
	for _, endpoint := range []string{"/api/resources/a", "/api/resources/a?checksum=invalid", "/api/settings?checksum=sha256", "https://example.com/api/resources/a?checksum=sha256"} {
		if RequestTimeout("GET", endpoint) != 30*time.Second {
			t.Fatal(endpoint)
		}
	}
	if RequestTimeout("POST", "/api/resources/a?checksum=sha256") != 30*time.Second {
		t.Fatal("write got long deadline")
	}
}

func TestChecksumUsesSelectedTransportAndRetainsCancellation(t *testing.T) {
	entered := make(chan struct{}, 1)
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("X-Auth") != "owned-token" {
			t.Error("lost session auth")
		}
		entered <- struct{}{}
		select {
		case <-r.Context().Done():
			return
		case <-time.After(25 * time.Millisecond):
			w.Write([]byte(`{"checksums":{"sha256":"owned"}}`))
		}
	}))
	defer server.Close()
	client := DirectClient()
	selected := client.Transport.(*http.Transport)
	selected.ResponseHeaderTimeout = time.Millisecond
	b, err := New()
	if err != nil {
		t.Fatal(err)
	}
	defer b.Close()
	id, err := b.Open(server.URL, "owned-token", client)
	if err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), time.Second)
	defer cancel()
	response, err := b.Request(ctx, id, "GET", "/api/resources/owned?checksum=sha256", nil)
	if err != nil || response.Status != 200 {
		t.Fatalf("long headers rejected: %#v %v", response, err)
	}
	if selected.ResponseHeaderTimeout != time.Millisecond {
		t.Fatal("mutated selected transport")
	}
	<-entered
	ctx2, stop := context.WithCancel(context.Background())
	finished := make(chan error, 1)
	go func() {
		_, err := b.Request(ctx2, id, "GET", "/api/resources/owned?checksum=sha256", nil)
		finished <- err
	}()
	<-entered
	stop()
	select {
	case err := <-finished:
		if err == nil {
			t.Fatal("cancelled request succeeded")
		}
	case <-time.After(time.Second):
		t.Fatal("cancel did not stop request")
	}
}
