package fbhttp

import (
	"context"
	"encoding/json"
	"hash/fnv"
	"io"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
)

const (
	appUpdatesGitHubReleasesURL     = "https://api.github.com/repos/Kkwans/Fileway/releases?per_page=30"
	appUpdatesGitHubLatestWebURL    = "https://github.com/Kkwans/Fileway/releases/latest"
	appUpdatesAllowedDownloadPrefix = "https://github.com/Kkwans/Fileway/releases/download/"
	appUpdatesCacheTTL              = 10 * time.Minute
)

var (
	appUpdatesCacheMu   sync.Mutex
	appUpdatesCacheBody []byte
	appUpdatesCacheTime time.Time
)

func appUpdatesReleasesHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}
	force := r.URL.Query().Get("refresh") == "1"

	appUpdatesCacheMu.Lock()
	if !force && len(appUpdatesCacheBody) > 0 && time.Since(appUpdatesCacheTime) < appUpdatesCacheTTL {
		cached := appUpdatesCacheBody
		appUpdatesCacheMu.Unlock()
		w.Header().Set("Content-Type", "application/json; charset=utf-8")
		w.Header().Set("X-Fileway-Update-Cache", "hit")
		w.WriteHeader(http.StatusOK)
		_, _ = w.Write(cached)
		return
	}
	stale := appUpdatesCacheBody
	appUpdatesCacheMu.Unlock()

	client := &http.Client{
		Timeout: 25 * time.Second,
		Transport: &http.Transport{
			Proxy: http.ProxyFromEnvironment,
		},
	}

	var body []byte
	req, err := http.NewRequestWithContext(r.Context(), http.MethodGet, appUpdatesGitHubReleasesURL, nil)
	if err == nil {
		req.Header.Set("Accept", "application/vnd.github+json")
		req.Header.Set("User-Agent", "Fileway-Server-UpdateProxy")
		if resp, doErr := client.Do(req); doErr == nil {
			defer resp.Body.Close()
			if resp.StatusCode == http.StatusOK {
				if b, readErr := io.ReadAll(io.LimitReader(resp.Body, 4*1024*1024)); readErr == nil && len(b) > 2 {
					body = b
				}
			}
		}
	}

	// Fallback when api.github.com is rate-limited (HTTP 403/429): resolve latest tag via github.com web redirect (no API rate limit).
	if len(body) == 0 {
		if synth, ok := fetchLatestReleaseViaWeb(r.Context()); ok {
			body = synth
		}
	}

	if len(body) == 0 {
		if len(stale) > 0 {
			w.Header().Set("Content-Type", "application/json; charset=utf-8")
			w.Header().Set("X-Fileway-Update-Cache", "stale")
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write(stale)
			return
		}
		http.Error(w, "upstream_unreachable", http.StatusBadGateway)
		return
	}

	appUpdatesCacheMu.Lock()
	appUpdatesCacheBody = body
	appUpdatesCacheTime = time.Now()
	appUpdatesCacheMu.Unlock()

	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("X-Fileway-Update-Cache", "miss")
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(body)
}

func fetchLatestReleaseViaWeb(ctx context.Context) ([]byte, bool) {
	noRedirect := &http.Client{
		Timeout: 15 * time.Second,
		Transport: &http.Transport{
			Proxy: http.ProxyFromEnvironment,
		},
		CheckRedirect: func(*http.Request, []*http.Request) error {
			return http.ErrUseLastResponse
		},
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodHead, appUpdatesGitHubLatestWebURL, nil)
	if err != nil {
		return nil, false
	}
	req.Header.Set("User-Agent", "Fileway-Server-UpdateProxy")
	resp, err := noRedirect.Do(req)
	if err != nil {
		return nil, false
	}
	_ = resp.Body.Close()

	loc := strings.TrimSpace(resp.Header.Get("Location"))
	const tagMarker = "/releases/tag/"
	idx := strings.Index(loc, tagMarker)
	if idx < 0 {
		return nil, false
	}
	tag := strings.TrimSpace(loc[idx+len(tagMarker):])
	if !strings.HasPrefix(tag, "android-") {
		return nil, false
	}
	ver := strings.TrimPrefix(tag, "android-")
	assetName := "fileway-android-" + ver + ".apk"
	downloadURL := appUpdatesAllowedDownloadPrefix + tag + "/" + assetName

	followClient := &http.Client{
		Timeout: 20 * time.Second,
		Transport: &http.Transport{
			Proxy: http.ProxyFromEnvironment,
		},
	}
	headReq, err := http.NewRequestWithContext(ctx, http.MethodHead, downloadURL, nil)
	if err != nil {
		return nil, false
	}
	headReq.Header.Set("User-Agent", "Fileway-Server-UpdateProxy")
	headResp, err := followClient.Do(headReq)
	if err != nil {
		return nil, false
	}
	_ = headResp.Body.Close()
	if headResp.StatusCode != http.StatusOK || headResp.ContentLength <= 0 {
		return nil, false
	}

	h := fnv.New64a()
	_, _ = h.Write([]byte(tag + "/" + assetName))
	assetID := int64(h.Sum64() & 0x7fffffffffffffff)
	if assetID <= 0 {
		assetID = 1
	}

	payload := []map[string]any{
		{
			"tag_name":   tag,
			"draft":      false,
			"prerelease": strings.Contains(ver, "preview"),
			"body":       "检测到新版本 " + ver + "（已通过 NAS 服务器自动绕过 GitHub API 限流获取；完整更新说明可点右上角链接查看）。",
			"assets": []map[string]any{
				{
					"id":                   assetID,
					"name":                 assetName,
					"browser_download_url": downloadURL,
					"size":                 headResp.ContentLength,
					"state":                "uploaded",
				},
			},
		},
	}
	encoded, err := json.Marshal(payload)
	if err != nil {
		return nil, false
	}
	return encoded, true
}

func appUpdatesDownloadHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}
	rawURL := strings.TrimSpace(r.URL.Query().Get("url"))
	if !strings.HasPrefix(rawURL, appUpdatesAllowedDownloadPrefix) {
		http.Error(w, "invalid_update_url", http.StatusBadRequest)
		return
	}
	parsed, err := url.Parse(rawURL)
	if err != nil || parsed.Scheme != "https" || !strings.EqualFold(parsed.Host, "github.com") {
		http.Error(w, "invalid_update_url", http.StatusBadRequest)
		return
	}
	client := &http.Client{
		Timeout: 10 * time.Minute,
		Transport: &http.Transport{
			Proxy: http.ProxyFromEnvironment,
		},
	}
	req, err := http.NewRequestWithContext(r.Context(), http.MethodGet, rawURL, nil)
	if err != nil {
		w.WriteHeader(http.StatusInternalServerError)
		return
	}
	req.Header.Set("User-Agent", "Fileway-Server-UpdateProxy")
	resp, err := client.Do(req)
	if err != nil {
		http.Error(w, "download_upstream_failed", http.StatusBadGateway)
		return
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK {
		http.Error(w, "download_upstream_status", resp.StatusCode)
		return
	}
	if cl := resp.Header.Get("Content-Length"); cl != "" {
		w.Header().Set("Content-Length", cl)
	}
	w.Header().Set("Content-Type", "application/vnd.android.package-archive")
	w.WriteHeader(http.StatusOK)
	_, _ = io.Copy(w, resp.Body)
}
