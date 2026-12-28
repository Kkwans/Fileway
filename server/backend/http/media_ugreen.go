package fbhttp

import (
	"context"
	"errors"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/ugreen"
	"github.com/gorilla/mux"
)

type ugreenArtwork struct {
	Path      string
	VideoID   int64
	ExpiresAt time.Time
}

type ugreenPlayback struct {
	Kind              int
	FileID, EpisodeID int64
	Version           string
	Generation        int64
	LastRenew         string
	Revision          int64
	Path              string
	VideoID           int64
	LibraryID         int64
	Viewer            uint
	Device            string
	ExpiresAt         time.Time
}

type ugreenService struct {
	// A single upstream account has one recent position per title. Order
	// ownership changes, progress writes and configuration replacement.
	control        sync.Mutex
	sessions       map[string]*ugreenWatchSession
	mu             sync.Mutex
	revision       int64
	verifiedViewer uint
	client         *ugreen.Client
	artworks       map[string]ugreenArtwork
	playbacks      map[string]ugreenPlayback
}

func (s *ugreenService) reset() {
	if s == nil {
		return
	}
	s.mu.Lock()
	s.revision = 0
	s.verifiedViewer = 0
	s.sessions = nil
	s.client = nil
	s.artworks = nil
	s.playbacks = nil
	s.mu.Unlock()
}

func (s *ugreenService) clientFor(ctx context.Context, d *data) (*ugreen.Client, error) {
	if s == nil || d.store.UGreen == nil {
		return nil, medialibrary.ErrInvalid
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	config, err := d.store.UGreen.Get()
	if err != nil {
		return nil, err
	}
	if config == nil {
		return nil, errors.New("ugreen connection is not configured")
	}
	if d.store.MediaProviderVault == nil {
		return nil, errors.New("ugreen credential vault is unavailable")
	}
	password, err := d.store.MediaProviderVault.Open(ugreen.PasswordScope, config.PasswordCiphertext)
	if err != nil {
		return nil, err
	}
	s.verifiedViewer = 0
	if proof := config.ProgressVerification; proof != nil && proof.Revision == config.Revision && config.Revision > 0 {
		s.verifiedViewer = proof.Viewer
	}
	if s.client != nil && s.revision == config.Revision {
		return s.client, nil
	}
	client, err := ugreen.New(ugreen.Config{Host: config.Host, Port: config.Port, Username: config.Username, Password: password, InsecureSkipVerify: config.InsecureSkipVerify})
	if err != nil {
		return nil, err
	}
	s.client, s.revision = client, config.Revision
	return client, nil
}

func (s *ugreenService) capability(client *ugreen.Client, viewer uint) (int64, bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if client != s.client {
		return 0, false
	}
	return s.revision, viewer != 0 && viewer == s.verifiedViewer
}

func ugreenRead(fn handleFunc) handleFunc {
	return withUser(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
		w.Header().Set("Cache-Control", "no-store")
		admin, err := providerAdmin(d)
		if err != nil || !admin {
			return writeCatalogError(w, http.StatusForbidden, "forbidden", "当前账号无权访问绿联影视源", false)
		}
		return fn(w, r, d)
	})
}

func ugreenConfigRead(fn handleFunc) handleFunc {
	return ugreenRead(fn)
}

type ugreenConnectionBody struct {
	ExpectedRevision   *int64 `json:"expectedRevision"`
	Host               string `json:"host"`
	Port               int    `json:"port"`
	Username           string `json:"username"`
	Password           string `json:"password"`
	InsecureSkipVerify bool   `json:"insecureSkipVerify"`
}

type ugreenConnectionView struct {
	Configured         bool   `json:"configured"`
	Host               string `json:"host,omitempty"`
	Port               int    `json:"port,omitempty"`
	Username           string `json:"username,omitempty"`
	InsecureSkipVerify bool   `json:"insecureSkipVerify"`
	Revision           int64  `json:"revision"`
}

func ugreenConnection(config *ugreen.ConnectionConfig) ugreenConnectionView {
	if config == nil {
		return ugreenConnectionView{InsecureSkipVerify: true}
	}
	return ugreenConnectionView{
		Configured:         true,
		Host:               config.Host,
		Port:               config.Port,
		Username:           config.Username,
		InsecureSkipVerify: config.InsecureSkipVerify,
		Revision:           config.Revision,
	}
}

var mediaUGreenConnectionHandler = ugreenConfigRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	if r.Method == http.MethodPut {
		d.ugreen.control.Lock()
		defer d.ugreen.control.Unlock()
	}
	if d.store.UGreen == nil {
		return writeCatalogError(w, http.StatusServiceUnavailable, "ugreen_unavailable", "绿联影视源暂不可用", true)
	}
	config, err := d.store.UGreen.Get()
	if err != nil {
		return ugreenError(w, err)
	}
	if r.Method == http.MethodGet {
		return renderJSON(w, r, ugreenConnection(config))
	}
	var body ugreenConnectionBody
	if decodeMediaScanBody(w, r, &body) != nil || strings.TrimSpace(body.Host) == "" || strings.TrimSpace(body.Username) == "" || body.Port < 0 || body.Port > 65535 {
		return writeCatalogError(w, http.StatusBadRequest, "invalid_request", "绿联连接信息无效", false)
	}
	if config != nil && (body.ExpectedRevision == nil || *body.ExpectedRevision != config.Revision) {
		return writeCatalogError(w, http.StatusConflict, "revision_conflict", "绿联连接配置已变化，请刷新", true)
	}
	if config == nil && body.ExpectedRevision != nil {
		return writeCatalogError(w, http.StatusConflict, "revision_conflict", "绿联连接配置已变化，请刷新", true)
	}
	if body.Password == "" && config == nil {
		return writeCatalogError(w, http.StatusBadRequest, "invalid_request", "请输入绿联账号密码", false)
	}
	if d.store.MediaProviderVault == nil {
		return writeCatalogError(w, http.StatusServiceUnavailable, "credential_store_unavailable", "绿联凭据存储暂不可用", true)
	}
	password := body.Password
	if password == "" {
		password, err = d.store.MediaProviderVault.Open(ugreen.PasswordScope, config.PasswordCiphertext)
		if err != nil {
			return ugreenError(w, err)
		}
	}
	ciphertext, _, err := d.store.MediaProviderVault.Seal(ugreen.PasswordScope, password)
	password = ""
	body.Password = ""
	if err != nil {
		return ugreenError(w, err)
	}
	port := body.Port
	if port == 0 {
		port = 9443
	}
	revision := int64(1)
	if config != nil {
		revision = config.Revision + 1
	}
	next := &ugreen.ConnectionConfig{Host: strings.TrimSpace(body.Host), Port: port, Username: strings.TrimSpace(body.Username), PasswordCiphertext: ciphertext, InsecureSkipVerify: body.InsecureSkipVerify, Revision: revision}
	if _, err := ugreen.New(ugreen.Config{Host: next.Host, Port: next.Port, Username: next.Username, Password: "validation", InsecureSkipVerify: next.InsecureSkipVerify}); err != nil {
		return writeCatalogError(w, http.StatusBadRequest, "invalid_request", "绿联连接信息无效", false)
	}
	if err := d.store.UGreen.Save(next); err != nil {
		return ugreenError(w, err)
	}
	ugreenServiceFrom(d).reset()
	return renderJSON(w, r, ugreenConnection(next))
})

var mediaUGreenCheckHandler = ugreenConfigRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	client, err := ugreenServiceFrom(d).clientFor(r.Context(), d)
	if err != nil {
		return ugreenError(w, err)
	}
	libraries, err := client.Libraries(r.Context())
	if err != nil {
		return ugreenError(w, err)
	}
	return renderJSON(w, r, struct {
		OK        bool             `json:"ok"`
		Libraries []ugreen.Library `json:"libraries"`
	}{OK: true, Libraries: libraries})
})

type ugreenArtworkView struct {
	ID  string `json:"id"`
	URL string `json:"url"`
}

type ugreenVideoView struct {
	ID           int64              `json:"id"`
	CategoryID   string             `json:"categoryId"`
	Name         string             `json:"name"`
	Year         int                `json:"year"`
	Score        float64            `json:"score"`
	Type         int                `json:"type"`
	Duration     int64              `json:"duration"`
	Introduction string             `json:"introduction"`
	Tagline      string             `json:"tagline"`
	LibraryID    int64              `json:"libraryId"`
	Clarity      int                `json:"clarity"`
	Poster       *ugreenArtworkView `json:"poster,omitempty"`
	Backdrop     *ugreenArtworkView `json:"backdrop,omitempty"`
}

func (s *ugreenService) videoView(value ugreen.Video) ugreenVideoView {
	return ugreenVideoView{ID: value.ID, CategoryID: value.CategoryID, Name: value.Name, Year: value.Year, Score: value.Score, Type: value.Type, Duration: value.Duration, Introduction: value.Introduction, Tagline: value.Tagline, LibraryID: value.LibraryID, Clarity: value.Clarity, Poster: s.artworkView(value.PosterPath, value.ID), Backdrop: s.artworkView(value.BackdropPath, value.ID)}
}

type ugreenFileView struct {
	ID          int64  `json:"id"`
	Name        string `json:"name"`
	Size        int64  `json:"size"`
	Duration    int64  `json:"duration"`
	Clarity     int    `json:"clarity"`
	ClarityShow string `json:"clarityShow"`
	Episode     int    `json:"episode"`
	Season      int    `json:"season"`
	EpisodeID   int64  `json:"episodeId"`
	EpisodeName string `json:"episodeName"`
	Version     string `json:"version"`
}

type ugreenActorView struct {
	ID         int64              `json:"id"`
	Name       string             `json:"name"`
	Role       string             `json:"role"`
	Department string             `json:"department"`
	Avatar     *ugreenArtworkView `json:"avatar,omitempty"`
}

type ugreenDetailView struct {
	Revision             int64             `json:"revision"`
	ProgressReadVerified bool              `json:"progressReadVerified"`
	ProgressWrite        bool              `json:"progressWrite"`
	Video                ugreenVideoView   `json:"video"`
	Actors               []ugreenActorView `json:"actors"`
	Files                []ugreenFileView  `json:"files"`
	Progress             int64             `json:"progressMs"`
	ProgressFileID       int64             `json:"progressFileId"`
}

func (s *ugreenService) ugreenDetail(value ugreen.MovieDetail) ugreenDetailView {
	actors := make([]ugreenActorView, 0, len(value.Actors))
	for _, actor := range value.Actors {
		actors = append(actors, ugreenActorView{ID: actor.ID, Name: actor.Name, Role: actor.Role, Department: actor.Department, Avatar: s.artworkView(actor.AvatarURL, 0)})
	}
	files := make([]ugreenFileView, 0, len(value.Files))
	for _, file := range value.Files {
		files = append(files, ugreenFileView{ID: file.FileID, Name: file.Name, Size: file.Size, Duration: file.Duration, Clarity: file.Clarity, ClarityShow: file.ClarityShow, Episode: file.Episode,
			Season: file.Season, EpisodeID: file.EpisodeID, EpisodeName: file.EpisodeName, Version: ugreenVersion(value.Video, file)})
	}
	progressFileID := int64(0)
	if value.PlayStatus.CurrentPlayTime > 0 {
		for _, file := range value.Files {
			path := value.PlayStatus.RecentlyPlayedFilePath
			if path != "" && file.Path == path || path == "" && len(value.Files) == 1 {
				if progressFileID != 0 || file.FileID <= 0 {
					progressFileID = 0
					break
				}
				progressFileID = file.FileID
			}
		}
		if _, ok := ugreenFindFile(value.Files, progressFileID, 0); !ok {
			progressFileID = 0
		}
	}
	return ugreenDetailView{Video: s.videoView(value.Video), Actors: actors, Files: files, Progress: value.PlayStatus.CurrentPlayTime, ProgressFileID: progressFileID}
}

var mediaUGreenLibrariesHandler = ugreenRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	client, err := ugreenServiceFrom(d).clientFor(r.Context(), d)
	if err != nil {
		return ugreenError(w, err)
	}
	libraries, err := client.Libraries(r.Context())
	if err != nil {
		return ugreenError(w, err)
	}
	revision, _ := d.ugreen.capability(client, d.user.ID)
	if revision == 0 {
		return ugreenChanged(w)
	}
	return renderJSON(w, r, struct {
		Items    []ugreen.Library `json:"items"`
		Revision int64            `json:"revision"`
	}{Items: libraries, Revision: revision})
})

var mediaUGreenHomeHandler = ugreenRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	client, err := ugreenServiceFrom(d).clientFor(r.Context(), d)
	if err != nil {
		return ugreenError(w, err)
	}
	libraries, err := client.Homepage(r.Context())
	if err != nil {
		return ugreenError(w, err)
	}
	revision, _ := d.ugreen.capability(client, d.user.ID)
	if revision == 0 {
		return ugreenChanged(w)
	}
	items := make([]ugreenLibraryPreviewView, 0, len(libraries))
	for _, library := range libraries {
		items = append(items, ugreenServiceFrom(d).libraryPreviewView(library))
	}
	return renderJSON(w, r, struct {
		Items    []ugreenLibraryPreviewView `json:"items"`
		Revision int64                      `json:"revision"`
	}{Items: items, Revision: revision})
})

var mediaUGreenItemsHandler = ugreenRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	libraryID, err := strconv.ParseInt(mux.Vars(r)["libraryId"], 10, 64)
	if err != nil || libraryID <= 0 {
		return writeCatalogError(w, http.StatusBadRequest, "invalid_request", "绿联媒体库编号无效", false)
	}
	page, limit, err := ugreenPage(r)
	if err != nil {
		return writeCatalogError(w, http.StatusBadRequest, "invalid_request", "绿联分页参数无效", false)
	}
	client, err := ugreenServiceFrom(d).clientFor(r.Context(), d)
	if err != nil {
		return ugreenError(w, err)
	}
	wall, err := client.PosterWall(r.Context(), libraryID, page, limit)
	if err != nil {
		return ugreenError(w, err)
	}
	revision, _ := d.ugreen.capability(client, d.user.ID)
	if revision == 0 {
		return ugreenChanged(w)
	}
	items := make([]ugreenVideoView, 0, len(wall.Videos))
	for _, video := range wall.Videos {
		items = append(items, ugreenServiceFrom(d).videoView(video))
	}
	return renderJSON(w, r, struct {
		Items    []ugreenVideoView `json:"items"`
		Total    int64             `json:"total"`
		HasMore  bool              `json:"hasMore"`
		Revision int64             `json:"revision"`
	}{Items: items, Total: wall.Total, HasMore: !wall.IsLastPage, Revision: revision})
})

func uniqueUGreenSearchVideos(videos []ugreen.Video) []ugreen.Video {
	result := make([]ugreen.Video, 0, len(videos))
	indexes := make(map[string]int, len(videos))
	for _, video := range videos {
		key := "tmdb:" + strconv.FormatInt(video.TMDBID, 10) + ":" + strconv.Itoa(video.Type)
		if video.TMDBID == 0 {
			key = "name:" + video.Name + ":" + strconv.Itoa(video.Year) + ":" + strconv.Itoa(video.Type)
		}
		if index, ok := indexes[key]; ok {
			if video.LocalCount > result[index].LocalCount {
				result[index] = video
			}
			continue
		}
		indexes[key] = len(result)
		result = append(result, video)
	}
	return result
}

var mediaUGreenSearchHandler = ugreenRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	keyword := strings.TrimSpace(r.URL.Query().Get("q"))
	if keyword == "" || len(keyword) > 200 {
		return writeCatalogError(w, http.StatusBadRequest, "invalid_request", "请输入有效的搜索关键词", false)
	}
	page, limit, err := ugreenPage(r)
	if err != nil {
		return writeCatalogError(w, http.StatusBadRequest, "invalid_request", "绿联分页参数无效", false)
	}
	client, err := ugreenServiceFrom(d).clientFor(r.Context(), d)
	if err != nil {
		return ugreenError(w, err)
	}
	result, err := client.Search(r.Context(), keyword, page, limit)
	if err != nil {
		return ugreenError(w, err)
	}
	revision, _ := d.ugreen.capability(client, d.user.ID)
	if revision == 0 {
		return ugreenChanged(w)
	}
	movieHits, tvHits := result.Movies.Videos, result.TV.Videos
	// Legacy callers group titles globally. Library-aware clients must be
	// able to select each distinct library and video ID.
	if r.URL.Query().Get("preserveLibraries") != "true" {
		movieHits, tvHits = uniqueUGreenSearchVideos(movieHits), uniqueUGreenSearchVideos(tvHits)
	}
	movies := make([]ugreenVideoView, 0, len(movieHits))
	for _, video := range movieHits {
		movies = append(movies, ugreenServiceFrom(d).videoView(video))
	}
	tv := make([]ugreenVideoView, 0, len(tvHits))
	for _, video := range tvHits {
		tv = append(tv, ugreenServiceFrom(d).videoView(video))
	}
	return renderJSON(w, r, struct {
		Movies   []ugreenVideoView `json:"movies"`
		TV       []ugreenVideoView `json:"tv"`
		Revision int64             `json:"revision"`
		HasMore  bool              `json:"hasMore"`
	}{Movies: movies, TV: tv, Revision: revision, HasMore: len(movies) > 0 && !result.Movies.IsLastPage || len(tv) > 0 && !result.TV.IsLastPage})
})

var mediaUGreenDetailHandler = ugreenRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	libraryID, err := strconv.ParseInt(mux.Vars(r)["libraryId"], 10, 64)
	if err != nil || libraryID <= 0 {
		return writeCatalogError(w, http.StatusBadRequest, "invalid_request", "绿联媒体库编号无效", false)
	}
	videoID, err := strconv.ParseInt(mux.Vars(r)["videoId"], 10, 64)
	if err != nil || videoID <= 0 {
		return writeCatalogError(w, http.StatusBadRequest, "invalid_request", "绿联影片编号无效", false)
	}
	client, err := ugreenServiceFrom(d).clientFor(r.Context(), d)
	if err != nil {
		return ugreenError(w, err)
	}
	kind, err := ugreenKind(r)
	if err != nil {
		return writeCatalogError(w, http.StatusBadRequest, "invalid_request", "绿联影片类型无效", false)
	}
	revision, verified := d.ugreen.capability(client, d.user.ID)
	if revision == 0 {
		return ugreenChanged(w)
	}
	if verified || kind != 0 {
		if err := client.CheckLibrary(r.Context(), libraryID); err != nil {
			return ugreenError(w, err)
		}
	}
	detail, err := client.Detail(r.Context(), videoID, libraryID, kind)
	if err != nil {
		return ugreenError(w, err)
	}
	if err := providerPostCheck(d, true); err != nil {
		return writeCatalogError(w, http.StatusForbidden, "forbidden", "当前账号无权访问绿联影视源", false)
	}
	if rev, allowed := d.ugreen.capability(client, d.user.ID); revision != rev || verified != allowed {
		return ugreenChanged(w)
	}
	view := d.ugreen.ugreenDetail(detail)
	view.Revision = revision
	if verified {
		view.ProgressReadVerified = true
		view.Progress = 0
		for _, file := range detail.Files {
			if !ugreen.CanReport(detail.Video, file) {
				continue
			}
			view.ProgressWrite = detail.PlayStatus.HasCurrentPlayTime
			if file.FileID == view.ProgressFileID && file.Path == detail.PlayStatus.RecentlyPlayedFilePath &&
				detail.PlayStatus.CurrentPlayTime <= file.Duration {
				view.Progress = detail.PlayStatus.CurrentPlayTime * 1000
			}
		}
		if view.Progress == 0 {
			view.ProgressFileID = 0
		}
	}
	return renderJSON(w, r, view)
})

func ugreenKind(r *http.Request) (int, error) {
	switch r.URL.Query().Get("type") {
	case "":
		return 0, nil
	case "1":
		return 1, nil
	case "2":
		return 2, nil
	default:
		return 0, medialibrary.ErrInvalid
	}
}

func ugreenPage(r *http.Request) (int, int, error) {
	page, limit := 1, 50
	if value := r.URL.Query().Get("page"); value != "" {
		parsed, err := strconv.Atoi(value)
		if err != nil || parsed < 1 {
			return 0, 0, errors.New("invalid page")
		}
		page = parsed
	}
	if value := r.URL.Query().Get("limit"); value != "" {
		parsed, err := strconv.Atoi(value)
		if err != nil || parsed < 1 || parsed > 100 {
			return 0, 0, errors.New("invalid limit")
		}
		limit = parsed
	}
	return page, limit, nil
}

func ugreenServiceFrom(d *data) *ugreenService {
	return d.ugreen
}

func ugreenError(w http.ResponseWriter, err error) (int, error) {
	var api *ugreen.APIError
	if errors.As(err, &api) {
		if api.Code == http.StatusForbidden {
			return writeCatalogError(w, http.StatusForbidden, "forbidden", "当前账号无权访问此绿联媒体库", false)
		}
		status := http.StatusBadGateway
		if api.Code >= 400 && api.Code < 500 {
			status = api.Code
		}
		return writeCatalogError(w, status, "ugreen_upstream", "绿联影视源暂时无法响应，请稍后重试", true)
	}
	if strings.Contains(err.Error(), "not configured") {
		return writeCatalogError(w, http.StatusNotFound, "ugreen_not_configured", "尚未配置绿联影视源", false)
	}
	return writeCatalogError(w, http.StatusServiceUnavailable, "ugreen_unavailable", "绿联影视源暂不可用", true)
}
