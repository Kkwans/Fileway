package tvupdate

import (
	"bytes"
	"crypto/rand"
	"crypto/rsa"
	"encoding/json"
	"io"
	"net/http"
	"net/netip"
	"net/url"
	"sync/atomic"
	"testing"
	"time"
)

func TestGitHubRedirectsAndAddresses(t *testing.T) {
	start, err := http.NewRequest(http.MethodGet, githubDownload+"android-tv-0.11.0/Fileway-TV-0.11.0.apk", nil)
	if err != nil {
		t.Fatal(err)
	}
	valid := "https://release-assets.githubusercontent.com/github-production-release-asset/123?sig=test"
	for _, endpoint := range []string{valid,
		"http://release-assets.githubusercontent.com/github-production-release-asset/123",
		"https://release-assets.githubusercontent.com:80/github-production-release-asset/123",
		"https://release-assets.githubusercontent.com.evil.invalid/github-production-release-asset/123",
		"https://user@release-assets.githubusercontent.com/github-production-release-asset/123",
		"https://api.github.com/repos/Kkwans/Fileway/releases/assets/1",
		"https://127.0.0.1/github-production-release-asset/123",
	} {
		u, err := url.Parse(endpoint)
		if err != nil {
			t.Fatal(err)
		}
		err = githubRedirect(&http.Request{URL: u}, []*http.Request{start})
		if (err == nil) != (endpoint == valid) {
			t.Fatalf("redirect %s: %v", endpoint, err)
		}
	}
	for _, raw := range []string{"127.0.0.1", "169.254.169.254", "10.1.2.3", "100.100.100.100", "192.0.2.1", "240.0.0.10", "::ffff:127.0.0.1", "fc00::1", "fe80::1", "64:ff9b::a01:203", "2001:db8::1"} {
		if publicGitHubIP(netip.MustParseAddr(raw)) {
			t.Fatalf("accepted non-public %s", raw)
		}
	}
	if !publicGitHubIP(netip.MustParseAddr("140.82.112.5")) {
		t.Fatal("rejected public IPv4")
	}
	if _, err := embeddedTrust(); err != nil {
		t.Fatal(err)
	}
}

type githubTransport func(*http.Request) (*http.Response, error)

func (f githubTransport) RoundTrip(req *http.Request) (*http.Response, error) { return f(req) }

func TestGitHubReleaseDownloadsOnlyUseRESTForListing(t *testing.T) {
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	fixture := &testSource{metadata: map[int64][]byte{}, apk: []byte("verified preview bytes")}
	testSignedRelease(t, fixture, key, "0.11.0", 26, true, "arm64-v8a")
	release := fixture.releases[0]
	base := "https://github.com/Kkwans/Fileway/releases/download/android-tv-0.11.0/"
	const cdn = "https://release-assets.githubusercontent.com/github-production-release-asset/123/"
	var lists, downloads atomic.Int32
	source := newGitHubSource()
	source.client.Transport = githubTransport(func(req *http.Request) (*http.Response, error) {
		resp := &http.Response{StatusCode: http.StatusOK, Header: make(http.Header), Body: http.NoBody, Request: req}
		var body []byte
		switch endpoint := req.URL.String(); endpoint {
		case githubAPI + "?per_page=100&page=1":
			lists.Add(1)
			var err error
			body, err = json.Marshal(fixture.releases)
			if err != nil {
				return nil, err
			}
		case base + manifestName, base + signatureName, base + "Fileway-TV-0.11.0.apk":
			resp.StatusCode = http.StatusFound
			resp.Header.Set("Location", cdn+endpoint[len(base):])
			return resp, nil
		case cdn + manifestName:
			body = fixture.metadata[release.Assets[0].ID]
		case cdn + signatureName:
			body = fixture.metadata[release.Assets[1].ID]
		case cdn + "Fileway-TV-0.11.0.apk":
			downloads.Add(1)
			body = fixture.apk
		default:
			t.Errorf("unexpected upstream URL %s", endpoint)
			resp.StatusCode = http.StatusTooManyRequests
			return resp, nil
		}
		resp.Body = io.NopCloser(bytes.NewReader(body))
		resp.ContentLength = int64(len(body))
		return resp, nil
	})
	s := newService(source, trustRoot{&key.PublicKey, originalSigner})
	t.Cleanup(s.Close)
	owner, device := Owner{1, "device-a"}, Device{25, 28, []string{"arm64-v8a"}}
	directory, failure := s.Check(t.Context(), owner, device)
	if failure != nil || directory.Incomplete || len(directory.Offers) != 1 || downloads.Load() != 0 {
		t.Fatalf("preview discovery: offers=%d downloads=%d failure=%+v", len(directory.Offers), downloads.Load(), failure)
	}
	status, failure := s.Start(t.Context(), owner, directory.Offers[0].ID)
	if failure != nil || waitReady(t, s, owner, status.ID).State != "ready" || lists.Load() != 1 || downloads.Load() != 1 {
		t.Fatalf("preview preparation: lists=%d downloads=%d failure=%+v", lists.Load(), downloads.Load(), failure)
	}
	// Replacing the APK under the same URL must still invalidate old handles.
	fixture.releases[0].Assets[2].ID++
	s.catalogAt = time.Time{}
	if _, failure := s.Status(t.Context(), owner, status.ID); failure != expired {
		t.Fatalf("download survived asset replacement: %+v", failure)
	}
}

func TestGitHubRejectsUnlistedReleasePaths(t *testing.T) {
	source := newGitHubSource()
	source.client.Transport = githubTransport(func(*http.Request) (*http.Response, error) {
		t.Fatal("invalid asset reached the network")
		return nil, nil
	})
	for _, asset := range []githubAsset{
		{releaseTag: "android-tv-0.11.0", Name: manifestName},
		{ID: 1, releaseTag: "android-tv-0.11.0/..", Name: signatureName},
		{ID: 1, releaseTag: "android-tv-0.11.0", Name: "Fileway-TV-0.10.9.apk"},
		{ID: 1, releaseTag: "android-tv-0.11.0", Name: "Fileway-TV-0.11.0.apk?redirect=1"},
		{ID: 1, releaseTag: "android-tv-0.11.0", Name: "../tv-update-v1.json"},
	} {
		if _, failure := source.openAsset(t.Context(), asset); failure != metadataUnavailable {
			t.Fatalf("accepted invalid asset %+v", asset)
		}
	}
}
func TestGitHubMetadataBatchBoundAndReuse(t *testing.T) {
	source := newGitHubSource()
	var batch [12]releaseMetadata
	for i := range batch {
		a := githubAsset{ID: int64(i*2 + 1), releaseTag: "android-tv-0.11.0", Name: manifestName, Size: 1, UpdatedAt: "fixed"}
		batch[i].manifestAsset = a
		a.ID++
		a.Name = signatureName
		batch[i].signatureAsset = a
	}
	var active, calls atomic.Int32
	gate := make(chan struct{})
	source.client.Transport = githubTransport(func(req *http.Request) (*http.Response, error) {
		n := active.Add(1)
		defer active.Add(-1)
		if n > 4 {
			t.Errorf("active requests: %d", n)
		}
		if calls.Add(1) == 4 {
			close(gate)
		}
		select {
		case <-gate:
		case <-time.After(3 * time.Second):
			t.Error("metadata requests did not overlap")
			return nil, io.ErrUnexpectedEOF
		}
		return &http.Response{StatusCode: http.StatusOK, Body: io.NopCloser(bytes.NewReader([]byte{1}))}, nil
	})
	for range 2 {
		source.readMetadata(t.Context(), batch[:])
		if calls.Load() != 24 {
			t.Fatalf("requests: %d", calls.Load())
		}
		for _, r := range batch {
			if r.failure != nil || len(r.signature) != 1 || len(r.payload) != 1 {
				t.Fatal("incomplete result")
			}
		}
	}
	source = newGitHubSource()
	calls.Store(0)
	source.client.Transport = githubTransport(func(req *http.Request) (*http.Response, error) {
		calls.Add(1)
		return &http.Response{StatusCode: http.StatusTooManyRequests, Body: http.NoBody}, nil
	})
	source.readMetadata(t.Context(), batch[:])
	if calls.Load() > 4 || batch[0].failure == nil || batch[0].failure.Status != http.StatusTooManyRequests {
		t.Fatalf("outage: calls=%d failure=%v", calls.Load(), batch[0].failure)
	}
}
