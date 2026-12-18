package transport

import (
	"context"
	"errors"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

const (
	catalogItems     = "/api/media-library/v1/catalog/items"
	catalogHome      = "/api/media-library/v1/home"
	catalogFavorites = catalogHome + "/rows/favorites"
	ordinaryRow      = catalogHome + "/rows/continue"
)

func TestCatalogHeaderBudgetAndSessionPool(t *testing.T) {
	var dials atomic.Int32
	closed := make(chan struct{}, 1)
	server := httptest.NewUnstartedServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/nas" + catalogItems, "/nas" + catalogHome, "/nas" + catalogFavorites, "/nas" + ordinaryRow:
		default:
			t.Error("catalog request lost base path or followed a redirect")
		}
		if r.Header.Get("X-Auth") != "owned-token" {
			t.Error("catalog request lost credentials")
		}
		if r.URL.RawQuery == "cursor=a%2Bb" {
			http.Redirect(w, r, "/elsewhere", http.StatusFound)
			return
		}
		select {
		case <-r.Context().Done():
		case <-time.After(25 * time.Millisecond):
			w.Write([]byte(`{"items":[]}`))
		}
	}))
	server.Config.ConnState = func(_ net.Conn, state http.ConnState) {
		if state == http.StateClosed {
			select {
			case closed <- struct{}{}:
			default:
			}
		}
	}
	server.StartTLS()
	defer server.Close()
	client := server.Client()
	selected := client.Transport.(*http.Transport)
	selected.ResponseHeaderTimeout = time.Millisecond
	selected.DialContext = func(ctx context.Context, network, addr string) (net.Conn, error) {
		dials.Add(1)
		return (&net.Dialer{}).DialContext(ctx, network, addr)
	}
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
	for _, endpoint := range []string{catalogHome, catalogFavorites, catalogFavorites + "?cursor=next%2Bpage", catalogItems} {
		page, err := b.Request(ctx, id, "GET", endpoint, nil)
		if err != nil || page.Status != http.StatusOK || page.Body != `{"items":[]}` || RequestTimeout("GET", endpoint) != 30*time.Second {
			t.Fatalf("cold page %s failed: %v %d", endpoint, err, page.Status)
		}
	}
	second, err := b.Request(ctx, id, "GET", catalogItems+"?cursor=a%2Bb", nil)
	if err != nil || second.Status != http.StatusFound || dials.Load() != 1 {
		t.Fatalf("continuation: %v status=%d dials=%d", err, second.Status, dials.Load())
	}
	s, _ := b.session(id)
	pool := s.catalogClient.Transport.(*http.Transport)
	if pool == selected || pool.ResponseHeaderTimeout != 30*time.Second || selected.ResponseHeaderTimeout != time.Millisecond ||
		RequestTimeout("GET", catalogItems) != 30*time.Second {
		t.Fatal("catalog policy changed shared transport or total budget")
	}
	if _, err := b.Request(ctx, id, "GET", ordinaryRow, nil); err == nil || err.Error() != "cannot connect to service" {
		t.Fatalf("ordinary read did not retain its short header timeout: %v", err)
	}
	select {
	case <-closed: // the ordinary request's connection
	case <-ctx.Done():
		t.Fatal("ordinary read did not close after timeout")
	}
	b.CloseSession(id)
	select {
	case <-closed:
	case <-ctx.Done():
		t.Fatal("session leaked idle catalog connection")
	}
}

type catalogCustomTransport struct{ http.RoundTripper }

func TestCatalogKeepsCustomTransport(t *testing.T) {
	for _, rt := range []http.RoundTripper{nil, catalogCustomTransport{http.DefaultTransport},
		&http.Transport{}, &http.Transport{ResponseHeaderTimeout: time.Minute}} {
		s := &Session{ctx: context.Background(), client: &http.Client{Transport: rt}}
		if s.requestClient("GET", catalogItems, requestOptions{catalog: true}) != s.client {
			t.Fatal("replaced custom transport or shortened existing header budget")
		}
	}
}

func TestCatalogPolicyScope(t *testing.T) {
	for _, endpoint := range []string{catalogItems, catalogHome, catalogFavorites, catalogFavorites + "?cursor=" + strings.Repeat("a", 4096)} {
		if !isCatalogRead("GET", endpoint, nil) || isCatalogRead("POST", endpoint, nil) ||
			isCatalogRead("HEAD", endpoint, nil) || isCatalogRead("GET", endpoint, []byte("{}")) {
			t.Fatal("only bodyless GET may use the cold-read budget")
		}
	}
	for _, endpoint := range []string{
		catalogItems + "/", catalogItems + "/child", catalogItems + "#x", catalogItems + "?cursor=%xx",
		"https://example.test" + catalogItems, "//example.test" + catalogItems,
		"/api/media-library/v1/catalog/%69tems", "/api/media-library/v1/catalog/facets",
		"/api/resources/?q=" + catalogItems, ordinaryRow, catalogHome + "/", catalogHome + "?cursor=x",
		"https://example.test" + catalogHome, "/api/media-library/v1/%68ome", catalogHome + "/rows/Favorites",
		catalogFavorites + "/", catalogFavorites + "#x", catalogFavorites + "?limit=12",
		catalogFavorites + "?cursor=", catalogFavorites + "?cursor=%xx", catalogFavorites + "?cursor=a&cursor=b",
		catalogFavorites + "?cursor=a&limit=12", catalogFavorites + "?cursor=a#x", catalogFavorites + "?cursor=a;b",
		catalogFavorites + "?cursor=" + strings.Repeat("a", 4097),
	} {
		if isCatalogRead("GET", endpoint, nil) {
			t.Errorf("unexpected catalog policy for %q", endpoint)
		}
	}
}

func TestCatalogRequestCancellation(t *testing.T) {
	for mode, endpoint := range map[string]string{"caller": catalogItems + "?limit=24&sort=newest", "session": catalogHome, "broker": catalogFavorites} {
		t.Run(mode, func(t *testing.T) {
			entered := make(chan struct{})
			server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				close(entered)
				<-r.Context().Done()
			}))
			defer server.Close()
			b, err := New()
			if err != nil {
				t.Fatal(err)
			}
			defer b.Close()
			id, err := b.Open(server.URL, "", nil)
			if err != nil {
				t.Fatal(err)
			}
			ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
			defer cancel()
			done := make(chan error, 1)
			go func() {
				_, err := b.Request(ctx, id, "GET", endpoint, nil)
				done <- err
			}()
			select {
			case <-entered:
			case <-ctx.Done():
				t.Fatal("request never started")
			}
			switch mode {
			case "caller":
				cancel()
			case "session":
				b.CloseSession(id)
			case "broker":
				b.Close()
			}
			select {
			case err := <-done:
				if !errors.Is(err, context.Canceled) {
					t.Fatalf("expected cancellation, got %v", err)
				}
			case <-time.After(time.Second):
				t.Fatal("request ignored cancellation")
			}
		})
	}
}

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
