package ugreen

import (
	"context"
	"net/http"
	"strings"
)

func (c *Client) CheckLibrary(ctx context.Context, libraryID int64) error {
	libraries, err := c.Libraries(ctx)
	if err != nil {
		return err
	}
	for _, library := range libraries {
		if library.ID == libraryID && library.CanView {
			return nil
		}
	}
	return &APIError{Code: http.StatusForbidden, Op: "media_lib/status"}
}

func CanReport(video Video, file FileInformation) bool {
	if video.ID <= 0 || video.LibraryID <= 0 || video.CategoryID == "" || file.FileID <= 0 ||
		strings.TrimSpace(file.Path) == "" || file.Duration <= 0 || file.Duration > 30*24*60*60 {
		return false
	}
	return video.Type == 1 && file.EpisodeID == 0 && file.Episode == 0 ||
		video.Type == 2 && file.EpisodeID > 0 && file.Episode >= 0 && file.Season >= 0
}

// ReportSeconds is only for connections verified with whole-second positions
// and durations. Never replay a POST, even on an expired-token response.
func (c *Client) ReportSeconds(ctx context.Context, video Video, file FileInformation, seconds int64) error {
	const op = "v1/video/recently_played/create"
	if !CanReport(video, file) || seconds < 0 || seconds > file.Duration {
		return &APIError{Code: http.StatusUnprocessableEntity, Op: op}
	}
	if err := c.ensureToken(ctx); err != nil {
		return err
	}
	c.mu.Lock()
	token := c.token
	c.mu.Unlock()
	body := map[string]any{
		"app_name": "Fileway",
		"recently_played": map[string]any{
			"category_id": video.CategoryID, "ug_video_info_id": video.ID,
			"media_lib_set_id": video.LibraryID, "video_type": video.Type,
			"ug_television_episode_id": file.EpisodeID, "episode": file.Episode,
			"recently_played_file_path": file.Path, "iso_ts": "",
			"current_play_time": seconds, "progress": float64(seconds) / float64(file.Duration),
		},
	}
	return c.doJSONOnce(ctx, http.MethodPost, op, nil, body, token, nil)
}
