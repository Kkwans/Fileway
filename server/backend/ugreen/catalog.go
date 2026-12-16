package ugreen

import (
	"context"
	"encoding/json"
	"net/http"
	"net/url"
	"strconv"
)

type Library struct {
	ID              int64  `json:"media_lib_set_id"`
	Name            string `json:"media_name"`
	VideoCount      int64  `json:"video_count"`
	ScrapedCount    int64  `json:"video_scraped_count"`
	StandaloneCount int64  `json:"standalone_video_count"`
	TotalFiles      int64  `json:"total_files"`
	ScannedFiles    int64  `json:"scanned_files"`
	Status          int    `json:"scan_status"`
	CanView         bool   `json:"could_view"`
}

type LibraryPreview struct {
	ID            int64    `json:"media_lib_set_id"`
	Name          string   `json:"media_name"`
	PosterPaths   []string `json:"poster_paths"`
	BackdropPaths []string `json:"backdrop_paths"`
	VideoCount    int64    `json:"video_count"`
	Order         int      `json:"order_sn"`
	CustomCover   string   `json:"custom_cover"`
}

type Video struct {
	ID           int64    `json:"ug_video_info_id"`
	CategoryID   string   `json:"category_id"`
	Name         string   `json:"name"`
	ReleaseDate  int64    `json:"release_date"`
	Score        float64  `json:"score"`
	Year         int      `json:"year"`
	LocalCount   int      `json:"local_count"`
	EpisodeCount int      `json:"episode_count"`
	CountryList  []int    `json:"country_list"`
	StyleList    []int    `json:"style_list"`
	FilePaths    []string `json:"file_path"`
	Introduction string   `json:"introduction"`
	Type         int      `json:"type"`
	PosterPath   string   `json:"poster_path"`
	BackdropPath string   `json:"backdrop_path"`
	Language     string   `json:"language"`
	Clarity      int      `json:"clarity"`
	LibraryID    int64    `json:"media_lib_set_id"`
	TMDBID       int64    `json:"tmdb_id"`
	DoubanID     int64    `json:"douban_id"`
	Duration     int64    `json:"duration"`
	Tagline      string   `json:"tagline"`
}

type PosterWall struct {
	Total      int64   `json:"total_num"`
	IsLastPage bool    `json:"is_last_page"`
	Videos     []Video `json:"video_arr"`
}

type Actor struct {
	ID           int64  `json:"ug_actor_id"`
	OnceID       string `json:"actor_once_id"`
	Name         string `json:"name"`
	Introduction string `json:"introduction"`
	AvatarURL    string `json:"avatar_url"`
	Role         string `json:"role"`
	Department   string `json:"department"`
}

type MediaInfo struct {
	Name      string `json:"name"`
	Path      string `json:"path"`
	ShowPath  string `json:"show_path"`
	Container string `json:"container"`
	Size      int64  `json:"size"`
	VideoInfo struct {
		Codec           string `json:"codec"`
		Resolution      string `json:"resolution"`
		Duration        int64  `json:"duration"`
		ResolutionLevel string `json:"resolution_level"`
	} `json:"video_info"`
	AudioInfo []struct {
		Codec    string `json:"codec"`
		Language string `json:"language"`
		Channels string `json:"channels"`
		Layout   string `json:"layout"`
	} `json:"audio_info"`
}

type FileInformation struct {
	FileID      int64  `json:"file_id"`
	Name        string `json:"name"`
	Path        string `json:"path"`
	ShowPath    string `json:"show_path"`
	Size        int64  `json:"size"`
	Clarity     int    `json:"clarity"`
	ClarityShow string `json:"clarity_show"`
	Duration    int64  `json:"duration"`
	Episode     int    `json:"episode"`
	Season      int    `json:"season"`
	EpisodeID   int64  `json:"ug_television_episode_id"`
	EpisodeName string `json:"ep_name"`
}

type PlayStatus struct {
	HasCurrentPlayTime     bool    `json:"-"`
	CurrentPlayTime        int64   `json:"current_play_time"`
	Progress               float64 `json:"progress"`
	WatchStatus            int     `json:"watch_status"`
	RecentlyPlayedFilePath string  `json:"recently_played_file_path"`
}

func (status *PlayStatus) UnmarshalJSON(raw []byte) error {
	type fields PlayStatus
	var value struct {
		fields
		Seconds *int64 `json:"current_play_time"`
	}
	if err := json.Unmarshal(raw, &value); err != nil {
		return err
	}
	*status = PlayStatus(value.fields)
	if value.Seconds != nil {
		status.HasCurrentPlayTime = true
		status.CurrentPlayTime = *value.Seconds
	}
	return nil
}

type MovieDetail struct {
	Video      Video             `json:"video_info"`
	Actors     []Actor           `json:"ug_actor_arr"`
	MediaInfo  MediaInfo         `json:"media_info"`
	Files      []FileInformation `json:"file_information"`
	PlayStatus PlayStatus        `json:"play_status"`
}

type TVDetail struct {
	Video      Video             `json:"video_info"`
	Actors     []Actor           `json:"ug_actor_arr"`
	Files      []FileInformation `json:"file_information"`
	PlayStatus PlayStatus        `json:"play_status"`
	Episodes   []struct {
		ID      int64        `json:"ug_television_episode_id"`
		Season  int          `json:"season"`
		Episode int          `json:"episode"`
		Name    string       `json:"ep_name"`
		Files   episodeFiles `json:"file_info"`
	} `json:"tv_info"`
}

type episodeFiles []FileInformation

// Some responses encode a single edition as an object instead of an array.
func (files *episodeFiles) UnmarshalJSON(data []byte) error {
	type source struct {
		FileInformation
		FilePath string `json:"file_path"`
	}
	var sources []source
	if len(data) > 0 && data[0] == '{' {
		sources = make([]source, 1)
		if err := json.Unmarshal(data, &sources[0]); err != nil {
			return err
		}
	} else if err := json.Unmarshal(data, &sources); err != nil {
		return err
	}
	for _, value := range sources {
		if value.Path == "" {
			value.Path = value.FilePath
		}
		*files = append(*files, value.FileInformation)
	}
	return nil
}

// Detail uses the TV endpoint only when requested. It does not accept a
// caller-supplied folder. getTV itself does not take a library ID.
func (c *Client) Detail(ctx context.Context, videoID, libraryID int64, kind int) (MovieDetail, error) {
	var detail MovieDetail
	var err error
	if kind == 2 {
		var tv TVDetail
		tv, err = c.TVDetail(ctx, videoID, "")
		detail = MovieDetail{Video: tv.Video, Actors: tv.Actors, PlayStatus: tv.PlayStatus}
		for _, ep := range tv.Episodes {
			for _, file := range ep.Files {
				file.Season, file.Episode, file.EpisodeID, file.EpisodeName = ep.Season, ep.Episode, ep.ID, ep.Name
				detail.Files = append(detail.Files, file)
			}
		}
		if len(tv.Episodes) == 0 {
			detail.Files = tv.Files
		}
	} else {
		detail, err = c.MovieDetail(ctx, videoID, libraryID)
	}
	if err != nil {
		return MovieDetail{}, err
	}
	v := detail.Video
	if kind == 0 && (v.ID == 0 || v.LibraryID == 0) {
		// Older getMovie responses may omit IDs. Explicitly typed requests
		// and verified progress sessions require the full upstream identity.
		if v.ID != 0 && v.ID != videoID || v.LibraryID != 0 && v.LibraryID != libraryID {
			return MovieDetail{}, &APIError{Code: 409, Op: "detail"}
		}
		return detail, nil
	}
	if v.ID != videoID || v.LibraryID != libraryID || kind != 0 && v.Type != kind {
		return MovieDetail{}, &APIError{Code: 409, Op: "detail"}
	}
	return detail, nil
}

type SearchWall struct {
	Total      int64   `json:"total_num"`
	IsLastPage bool    `json:"is_last_page"`
	Videos     []Video `json:"-"`
}

func (w *SearchWall) UnmarshalJSON(data []byte) error {
	var raw struct {
		Total      int64 `json:"total_num"`
		IsLastPage bool  `json:"is_last_page"`
		Videos     []struct {
			Video Video `json:"video_info"`
		} `json:"video_arr"`
	}
	if err := json.Unmarshal(data, &raw); err != nil {
		return err
	}
	w.Total = raw.Total
	w.IsLastPage = raw.IsLastPage
	w.Videos = make([]Video, len(raw.Videos))
	for index, item := range raw.Videos {
		w.Videos[index] = item.Video
	}
	return nil
}

type SearchResult struct {
	Movies      SearchWall `json:"movies_list"`
	TV          SearchWall `json:"tv_list"`
	Collections PosterWall `json:"collection_list"`
}

func (c *Client) Libraries(ctx context.Context) ([]Library, error) {
	var out struct {
		Items []Library `json:"media_lib_scan_status_arr"`
	}
	if err := c.DoJSON(ctx, http.MethodGet, "v2/video/media_lib/status", nil, nil, &out); err != nil {
		return nil, err
	}
	return out.Items, nil
}

func (c *Client) Homepage(ctx context.Context) ([]LibraryPreview, error) {
	var out struct {
		Items []LibraryPreview `json:"media_lib_info_list"`
	}
	if err := c.DoJSON(ctx, http.MethodGet, "v1/video/homepage/media_list", nil, nil, &out); err != nil {
		return nil, err
	}
	return out.Items, nil
}

func (c *Client) PosterWall(ctx context.Context, libraryID int64, page, pageSize int) (PosterWall, error) {
	if libraryID <= 0 || page < 1 || pageSize < 1 || pageSize > 100 {
		return PosterWall{}, &APIError{Code: 422, Op: "poster-wall"}
	}
	query := url.Values{
		"media_lib_set_id":   {strconv.FormatInt(libraryID, 10)},
		"classification":     {strconv.FormatInt(libraryID, 10)},
		"page":               {strconv.Itoa(page)},
		"page_size":          {strconv.Itoa(pageSize)},
		"sort_type":          {"2"},
		"order_type":         {"2"},
		"clarity":            {"-1"},
		"release_date_begin": {"-9999999999"},
		"release_date_end":   {"-9999999999"},
		"language":           {"zh-CN"},
	}
	var out PosterWall
	if err := c.DoJSON(ctx, http.MethodGet, "v2/video/mediaLibSet/poster-wall", query, nil, &out); err != nil {
		return PosterWall{}, err
	}
	return out, nil
}

func (c *Client) Search(ctx context.Context, keyword string, page, pageSize int) (SearchResult, error) {
	if keyword == "" || page < 1 || pageSize < 1 || pageSize > 100 {
		return SearchResult{}, &APIError{Code: 422, Op: "search"}
	}
	query := url.Values{"keyword": {keyword}, "page": {strconv.Itoa(page)}, "pageSize": {strconv.Itoa(pageSize)}, "language": {"zh-CN"}}
	var out SearchResult
	if err := c.DoJSON(ctx, http.MethodGet, "v1/video/search", query, nil, &out); err != nil {
		return SearchResult{}, err
	}
	return out, nil
}

func (c *Client) MovieDetail(ctx context.Context, videoID, libraryID int64) (MovieDetail, error) {
	if videoID <= 0 || libraryID <= 0 {
		return MovieDetail{}, &APIError{Code: 422, Op: "getMovie"}
	}
	query := url.Values{"id": {strconv.FormatInt(videoID, 10)}, "media_lib_set_id": {strconv.FormatInt(libraryID, 10)}, "fileVersion": {"true"}}
	var out MovieDetail
	if err := c.DoJSON(ctx, http.MethodGet, "v1/video/details/getMovie", query, nil, &out); err != nil {
		return MovieDetail{}, err
	}
	return out, nil
}

func (c *Client) TVDetail(ctx context.Context, videoID int64, folderPath string) (TVDetail, error) {
	if videoID <= 0 {
		return TVDetail{}, &APIError{Code: 422, Op: "getTV"}
	}
	if folderPath == "" {
		folderPath = "ALL"
	}
	query := url.Values{"ug_video_info_id": {strconv.FormatInt(videoID, 10)}, "folder_path": {folderPath}}
	var out TVDetail
	if err := c.DoJSON(ctx, http.MethodGet, "v2/video/details/getTV", query, nil, &out); err != nil {
		return TVDetail{}, err
	}
	return out, nil
}
