package tvupdate

import (
	"context"
	"net/http"
	"regexp"
	"strings"
)

// GitHub's public release pages are used only when the anonymous REST
// quota is exhausted. The HTML is a discovery hint, never a trust root.
const publicReleases = "https://github.com/Kkwans/Fileway/releases"

var webDigest = regexp.MustCompile(`value="(sha256:[0-9a-f]{64})"`)

func (source *githubSource) publicFile(ctx context.Context, path, accept string, limit int64) ([]byte, bool) {
	resp, failure := source.request(ctx, path, accept, "")
	if failure != nil {
		return nil, false
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, false
	}
	data, err := readBounded(resp.Body, limit)
	return data, err == nil
}

func webRelease(page string) (string, bool) {
	for _, section := range strings.Split(page, `<section id="release-`)[1:] {
		tag, _, ok := strings.Cut(section, `"`)
		if !ok || !tvTag.MatchString(tag) {
			continue
		}
		scope, _, end := strings.Cut(section, "</section>")
		if !end || !strings.Contains(scope, `href="/Kkwans/Fileway/releases/tag/`+tag+`"`) {
			return "", false
		}
		return tag, strings.Contains(scope, ">Pre-release</span>")
	}
	return "", false
}

func listedDigest(page, tag, name string) string {
	path := `href="/Kkwans/Fileway/releases/download/` + tag + "/" + name + `"`
	if !validReleaseAsset(tag, name) || strings.Count(page, path) != 1 {
		return ""
	}
	_, tail, _ := strings.Cut(page, path)
	row, _, ok := strings.Cut(tail, "</li>")
	if !ok || strings.Contains(row, "<li ") {
		return ""
	}
	hashes := webDigest.FindAllStringSubmatch(row, 2)
	if len(hashes) != 1 {
		return ""
	}
	return hashes[0][1]
}

// Only a currently listed, independently signed release with matching
// published checksums can be offered. A partial listing cannot establish
// that the device is current or that an unrelated release was withdrawn.
func (source *githubSource) publicCandidate(ctx context.Context, trust trustRoot) (candidate, bool) {
	page, ok := source.publicFile(ctx, publicReleases+"?q=Fileway+TV", "text/html", catalogPageLimit)
	if !ok {
		return candidate{}, false
	}
	tag, preview := webRelease(string(page))
	if tag == "" {
		return candidate{}, false
	}
	assets, ok := source.publicFile(ctx, publicReleases+"/expanded_assets/"+tag, "text/html", catalogPageLimit)
	if !ok {
		return candidate{}, false
	}
	list := string(assets)
	read := func(name string, limit int64) []byte {
		digest := listedDigest(list, tag, name)
		if digest == "" {
			return nil
		}
		body, ok := source.publicFile(ctx, githubDownload+tag+"/"+name, "application/octet-stream", limit)
		if !ok || !matchesDigest(body, digest) {
			return nil
		}
		return body
	}
	payload := read(manifestName, manifestLimit)
	if len(payload) == 0 {
		return candidate{}, false
	}
	signature := read(signatureName, signatureLimit)
	m, ok := trust.parse(payload, signature)
	if !ok || m.Tag != tag || (m.Channel == "preview") != preview || listedDigest(list, tag, m.APKName) != "sha256:"+m.SHA256 {
		return candidate{}, false
	}
	// The public page carries no integer ID. Use the signed digest as the
	// cache identity in a distinct namespace, without inventing an API ID.
	return candidate{manifest: m, payload: payload, signature: signature, apk: githubAsset{
		releaseTag: tag, webVerified: true, Name: m.APKName, Size: m.Size, Digest: "sha256:" + m.SHA256,
	}}, true
}
