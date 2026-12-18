package tvupdate

import (
	"bytes"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"fmt"
	"io"
	"net/http"
	"testing"
	"time"
)

func TestRateLimitedDirectoryRecoversOnlyVerifiedPublicRelease(t *testing.T) {
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	f := &testSource{metadata: map[int64][]byte{}, apk: []byte("approved")}
	testSignedRelease(t, f, key, "0.11.0", 26, true, "arm64-v8a")
	tag := f.releases[0].Tag
	files := map[string][]byte{manifestName: f.metadata[78], signatureName: f.metadata[79], "Fileway-TV-0.11.0.apk": f.apk}
	source := newGitHubSource()
	var bad bool
	source.client.Transport = githubTransport(func(r *http.Request) (*http.Response, error) {
		var b []byte
		status := 200
		h := make(http.Header)
		switch u := r.URL.String(); u {
		case githubAPI + "?per_page=100&page=1":
			status = 403
			h.Set("X-RateLimit-Remaining", "0")
		case publicReleases + "?q=Fileway+TV":
			b = []byte(`<section id="release-android-tv-0.11.0"><a href="/Kkwans/Fileway/releases/tag/android-tv-0.11.0">TV</a><span>Pre-release</span></section>`)
		case publicReleases + "/expanded_assets/" + tag:
			for name, v := range files {
				b = append(b, fmt.Sprintf(`<li href="/Kkwans/Fileway/releases/download/%s/%s"><span value="sha256:%x"></span></li>`, tag, name, sha256.Sum256(v))...)
			}
		default:
			for name, v := range files {
				if u == githubDownload+tag+"/"+name {
					b = v
					if bad && name == signatureName {
						b = []byte("corrupted")
					}
				}
			}
			if b == nil {
				t.Errorf("unexpected path %s", u)
				status = 404
			}
		}
		return &http.Response{StatusCode: status, Header: h, ContentLength: int64(len(b)), Body: io.NopCloser(bytes.NewReader(b)), Request: r}, nil
	})
	s := newService(source, trustRoot{&key.PublicKey, originalSigner})
	defer s.Close()
	owner := Owner{Account: 1}
	dev := Device{25, 28, []string{"arm64-v8a"}}
	d, failure := s.Check(t.Context(), owner, dev)
	if failure != nil || len(d.Offers) != 1 || d.Incomplete {
		t.Fatalf("failed to recover: %+v", failure)
	}
	status, failure := s.Start(t.Context(), owner, d.Offers[0].ID)
	if failure != nil || waitReady(t, s, owner, status.ID).State != "ready" {
		t.Fatal("download failed")
	}
	dev.VersionCode = 26
	if d, err := s.Check(t.Context(), owner, dev); err != nil || !d.Incomplete || len(d.Offers) != 0 {
		t.Fatal("partial list claimed current")
	}
	bad = true
	s.catalogAt = time.Time{}
	if _, err := s.Check(t.Context(), owner, dev); err == nil || err.Code != "UPSTREAM_RATE_LIMITED" {
		t.Fatal("accepted corrupt fallback")
	}
}
