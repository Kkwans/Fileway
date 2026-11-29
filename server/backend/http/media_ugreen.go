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
	Path      string
	VideoID   int64
	LibraryID int64
	Viewer    uint
	Device    string
	ExpiresAt time.Time
}

type ugreenService struct {
	mu        sync.Mutex
	revision  int64
	client    *ugreen.Client
	artworks  map[string]ugreenArtwork
	playbacks map[string]ugreenPlayback
}

func (s *ugreenService) reset() {
	if s == nil {
		return
	}
	s.mu.Lock()
	s.revision = 0
	s.client = nil
	s.artworks = nil
	s.playbacks = nil
	s.mu.Unlock()
}

func (s *ugreenService) clientFor(ctx context.Context, d *data) (*ugreen.Client, error) {
	if s == nil || d.store.UGreen == nil {
		return nil, medialibrary.ErrInvalid
	}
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
	s.mu.Lock()
	defer s.mu.Unlock()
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
	return providerConfig(withAdmin(fn))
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
	Configured bool   `json:"configured"`
	Host       string `json:"host,omitempty"`
	Port       int    `json:"port,omitempty"`
	Username   string `json:"username,omitempty"`
	Revision   int64  `json:"revision"`
}

func ugreenConnection(config *ugreen.ConnectionConfig) ugreenConnectionView {
	if config == nil {
		return ugreenConnectionView{}
	}
	return ugreenConnectionView{Configured: true, Host: config.Host, Port: config.Port, Username: config.Username, Revision: config.Revision}
}

var mediaUGreenConnectionHandler = ugreenConfigRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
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
}

type ugreenActorView struct {
	ID         int64              `json:"id"`
	Name       string             `json:"name"`
	Role       string             `json:"role"`
	Department string             `json:"department"`
	Avatar     *ugreenArtworkView `json:"avatar,omitempty"`
}

type ugreenDetailView struct {
	Video          ugreenVideoView   `json:"video"`
	Actors         []ugreenActorView `json:"actors"`
	Files          []ugreenFileView  `json:"files"`
	Progress       int64             `json:"progressMs"`
	ProgressFileID int64             `json:"progressFileId"`
}

func (s *ugreenService) ugreenDetail(value ugreen.MovieDetail) ugreenDetailView {
	actors := make([]ugreenActorView, 0, len(value.Actors))
	for _, actor := range value.Actors {
		actors = append(actors, ugreenActorView{ID: actor.ID, Name: actor.Name, Role: actor.Role, Department: actor.Department, Avatar: s.artworkView(actor.AvatarURL, 0)})
	}
	files := make([]ugreenFileView, 0, len(value.Files))
	for _, file := range value.Files {
		files = append(files, ugreenFileView{ID: file.FileID, Name: file.Name, Size: file.Size, Duration: file.Duration, Clarity: file.Clarity, ClarityShow: file.ClarityShow, Episode: file.Episode})
	}
	progressFileID := int64(0)
	if value.PlayStatus.CurrentPlayTime > 0 {
		for _, file := range value.Files {
			if file.Path == value.PlayStatus.RecentlyPlayedFilePath || len(value.Files) == 1 {
				progressFileID = file.FileID
				break
			}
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
	return renderJSON(w, r, struct {
		Items []ugreen.Library `json:"items"`
	}{Items: libraries})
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
	items := make([]ugreenLibraryPreviewView, 0, len(libraries))
	for _, library := range libraries {
		items = append(items, ugreenServiceFrom(d).libraryPreviewView(library))
	}
	return renderJSON(w, r, struct {
		Items []ugreenLibraryPreviewView `json:"items"`
	}{Items: items})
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
	items := make([]ugreenVideoView, 0, len(wall.Videos))
	for _, video := range wall.Videos {
		items = append(items, ugreenServiceFrom(d).videoView(video))
	}
	return renderJSON(w, r, struct {
		Items   []ugreenVideoView `json:"items"`
		Total   int64             `json:"total"`
		HasMore bool              `json:"hasMore"`
	}{Items: items, Total: wall.Total, HasMore: !wall.IsLastPage})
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
	movies := make([]ugreenVideoView, 0, len(result.Movies.Videos))
	for _, video := range uniqueUGreenSearchVideos(result.Movies.Videos) {
		movies = append(movies, ugreenServiceFrom(d).videoView(video))
	}
	tv := make([]ugreenVideoView, 0, len(result.TV.Videos))
	for _, video := range uniqueUGreenSearchVideos(result.TV.Videos) {
		tv = append(tv, ugreenServiceFrom(d).videoView(video))
	}
	return renderJSON(w, r, struct {
		Movies []ugreenVideoView `json:"movies"`
		TV     []ugreenVideoView `json:"tv"`
	}{Movies: movies, TV: tv})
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
	detail, err := client.MovieDetail(r.Context(), videoID, libraryID)
	if err != nil {
		return ugreenError(w, err)
	}
	return renderJSON(w, r, ugreenServiceFrom(d).ugreenDetail(detail))
})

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
