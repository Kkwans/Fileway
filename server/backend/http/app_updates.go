package fbhttp

import (
	"io"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
)

const (
	appUpdatesGitHubReleasesURL = "https://api.github.com/repos/Kkwans/Fileway/releases?per_page=30"
	appUpdatesAllowedDownloadPrefix = "https://github.com/Kkwans/Fileway/releases/download/"
	appUpdatesCacheTTL = 10 * time.Minute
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
	req, err := http.NewRequestWithContext(r.Context(), http.MethodGet, appUpdatesGitHubReleasesURL, nil)
	if err != nil {
		w.WriteHeader(http.StatusInternalServerError)
		return
	}
	req.Header.Set("Accept", "application/vnd.github+json")
	req.Header.Set("User-Agent", "Fileway-Server-UpdateProxy")

	resp, err := client.Do(req)
	if err != nil {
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
	defer resp.Body.Close()

	body, readErr := io.ReadAll(io.LimitReader(resp.Body, 4*1024*1024))
	if readErr != nil || resp.StatusCode != http.StatusOK {
		if len(stale) > 0 {
			w.Header().Set("Content-Type", "application/json; charset=utf-8")
			w.Header().Set("X-Fileway-Update-Cache", "stale")
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write(stale)
			return
		}
		status := resp.StatusCode
		if status < 400 {
			status = http.StatusBadGateway
		}
		http.Error(w, "upstream_error", status)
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
