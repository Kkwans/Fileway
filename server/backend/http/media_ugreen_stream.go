package fbhttp

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"io"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/Kkwans/nas-file-browser/backend/ugreen"
	"github.com/gorilla/mux"
)

const ugreenMediaLeaseTTL = 10 * time.Minute
const ugreenArtworkMaxBytes = 10 << 20

type ugreenLibraryPreviewView struct {
	ID         int64               `json:"id"`
	Name       string              `json:"name"`
	VideoCount int64               `json:"videoCount"`
	Posters    []ugreenArtworkView `json:"posters"`
	Backdrops  []ugreenArtworkView `json:"backdrops"`
}

func (s *ugreenService) artworkView(path string, videoID int64) *ugreenArtworkView {
	if strings.TrimSpace(path) == "" {
		return nil
	}
	id := s.artworkRef(path, videoID)
	return &ugreenArtworkView{ID: id, URL: "/api/media-library/v1/ugreen/artwork/" + id}
}

func (s *ugreenService) artworkRef(path string, videoID int64) string {
	sum := sha256.Sum256([]byte(strconv.FormatInt(videoID, 10) + "\n" + path))
	id := hex.EncodeToString(sum[:])
	now := time.Now()
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.artworks == nil {
		s.artworks = make(map[string]ugreenArtwork)
	}
	for key, value := range s.artworks {
		if !now.Before(value.ExpiresAt) {
			delete(s.artworks, key)
		}
	}
	s.artworks[id] = ugreenArtwork{Path: path, VideoID: videoID, ExpiresAt: now.Add(ugreenMediaLeaseTTL)}
	return id
}

func (s *ugreenService) artwork(id string) (ugreenArtwork, bool) {
	now := time.Now()
	s.mu.Lock()
	defer s.mu.Unlock()
	value, ok := s.artworks[id]
	if !ok || !now.Before(value.ExpiresAt) {
		delete(s.artworks, id)
		return ugreenArtwork{}, false
	}
	return value, true
}

func (s *ugreenService) libraryPreviewView(value ugreen.LibraryPreview) ugreenLibraryPreviewView {
	posters := make([]ugreenArtworkView, 0, len(value.PosterPaths))
	for _, path := range value.PosterPaths {
		if view := s.artworkView(path, value.ID); view != nil {
			posters = append(posters, *view)
		}
	}
	backdrops := make([]ugreenArtworkView, 0, len(value.BackdropPaths))
	for _, path := range value.BackdropPaths {
		if view := s.artworkView(path, value.ID); view != nil {
			backdrops = append(backdrops, *view)
		}
	}
	return ugreenLibraryPreviewView{ID: value.ID, Name: value.Name, VideoCount: value.VideoCount, Posters: posters, Backdrops: backdrops}
}

func (s *ugreenService) createPlayback(viewer uint, device, path string, videoID, libraryID int64) (string, time.Time, error) {
	var random [32]byte
	if _, err := rand.Read(random[:]); err != nil {
		return "", time.Time{}, err
	}
	id := base64.RawURLEncoding.EncodeToString(random[:])
	expires := time.Now().Add(ugreenMediaLeaseTTL)
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.playbacks == nil {
		s.playbacks = make(map[string]ugreenPlayback)
	}
	for key, value := range s.playbacks {
		if !time.Now().Before(value.ExpiresAt) {
			delete(s.playbacks, key)
		}
	}
	s.playbacks[id] = ugreenPlayback{Path: path, VideoID: videoID, LibraryID: libraryID, Viewer: viewer, Device: device, ExpiresAt: expires}
	return id, expires, nil
}

func (s *ugreenService) playback(id string, viewer uint, device string) (ugreenPlayback, bool) {
	now := time.Now()
	s.mu.Lock()
	defer s.mu.Unlock()
	value, ok := s.playbacks[id]
	if !ok || !now.Before(value.ExpiresAt) || value.Viewer != viewer || value.Device != device {
		delete(s.playbacks, id)
		return ugreenPlayback{}, false
	}
	return value, true
}

var mediaUGreenArtworkHandler = mediaLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	service := ugreenServiceFrom(d)
	artwork, ok := service.artwork(mux.Vars(r)["artworkId"])
	if !ok {
		return writeCatalogError(w, http.StatusNotFound, "artwork_not_found", "图片已过期，请刷新", true)
	}
	client, err := service.clientFor(r.Context(), d)
	if err != nil {
		return ugreenError(w, err)
	}
	response, err := client.Image(r.Context(), artwork.Path, artwork.VideoID, 3)
	if err != nil {
		return ugreenError(w, err)
	}
	defer response.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(response.Body, ugreenArtworkMaxBytes+1))
	if err != nil || len(raw) > ugreenArtworkMaxBytes {
		return writeCatalogError(w, http.StatusBadGateway, "artwork_unavailable", "图片读取失败，请重试", true)
	}
	contentType := ugreenImageType(raw)
	w.Header().Set("Content-Type", contentType)
	w.Header().Set("Cache-Control", "private, max-age=300")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	if r.Method == http.MethodHead {
		w.WriteHeader(http.StatusOK)
		return 0, nil
	}
	_, _ = w.Write(raw)
	return 0, nil
})

func ugreenImageType(raw []byte) string {
	if len(raw) >= 12 && string(raw[:4]) == "RIFF" && string(raw[8:12]) == "WEBP" {
		return "image/webp"
	}
	if len(raw) >= 8 && string(raw[:8]) == "\x89PNG\r\n\x1a\n" {
		return "image/png"
	}
	if len(raw) >= 3 && raw[0] == 0xff && raw[1] == 0xd8 && raw[2] == 0xff {
		return "image/jpeg"
	}
	return "application/octet-stream"
}

var mediaUGreenPlaybackHandler = mediaLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	libraryID, err := strconv.ParseInt(mux.Vars(r)["libraryId"], 10, 64)
	if err != nil || libraryID <= 0 {
		return writeCatalogError(w, http.StatusBadRequest, "invalid_request", "绿联媒体库编号无效", false)
	}
	videoID, err := strconv.ParseInt(mux.Vars(r)["videoId"], 10, 64)
	if err != nil || videoID <= 0 {
		return writeCatalogError(w, http.StatusBadRequest, "invalid_request", "绿联影片编号无效", false)
	}
	var body struct {
		FileID int64 `json:"fileId"`
	}
	if decodeMediaScanBody(w, r, &body) != nil || body.FileID < 0 {
		return writeCatalogError(w, http.StatusBadRequest, "invalid_request", "请选择有效的播放文件", false)
	}
	service := ugreenServiceFrom(d)
	client, err := service.clientFor(r.Context(), d)
	if err != nil {
		return ugreenError(w, err)
	}
	detail, err := client.MovieDetail(r.Context(), videoID, libraryID)
	if err != nil {
		return ugreenError(w, err)
	}
	selected := -1
	for i := range detail.Files {
		if detail.Files[i].FileID == body.FileID {
			selected = i
			break
		}
	}
	if selected < 0 && body.FileID == 0 && len(detail.Files) == 1 {
		selected = 0
	}
	if selected < 0 {
		return writeCatalogError(w, http.StatusBadRequest, "invalid_request", "请选择有效的播放文件", false)
	}
	file := detail.Files[selected]
	if strings.TrimSpace(file.Path) == "" {
		return writeCatalogError(w, http.StatusNotFound, "playback_unavailable", "绿联暂时未提供可播放文件", true)
	}
	lease, expires, err := service.createPlayback(d.user.ID, d.deviceSession, file.Path, videoID, libraryID)
	if err != nil {
		return ugreenError(w, err)
	}
	return renderJSON(w, r, struct {
		URL       string    `json:"url"`
		ExpiresAt time.Time `json:"expiresAt"`
	}{URL: "/api/media-library/v1/ugreen/streams/" + lease, ExpiresAt: expires})
})

var mediaUGreenStreamHandler = mediaLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	service := ugreenServiceFrom(d)
	playback, ok := service.playback(mux.Vars(r)["lease"], d.user.ID, d.deviceSession)
	if !ok {
		return writeCatalogError(w, http.StatusNotFound, "playback_expired", "播放地址已过期，请重新播放", true)
	}
	client, err := service.clientFor(r.Context(), d)
	if err != nil {
		return ugreenError(w, err)
	}
	response, err := client.OriginalFile(r.Context(), playback.Path, playback.VideoID, playback.LibraryID, r.Header.Get("Range"))
	if err != nil {
		return ugreenError(w, err)
	}
	defer response.Body.Close()
	for _, header := range []string{"Content-Type", "Content-Length", "Content-Range", "Accept-Ranges", "Last-Modified", "ETag"} {
		if value := response.Header.Get(header); value != "" {
			w.Header().Set(header, value)
		}
	}
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(response.StatusCode)
	if r.Method != http.MethodHead {
		_, _ = io.Copy(w, response.Body)
	}
	return 0, nil
})
