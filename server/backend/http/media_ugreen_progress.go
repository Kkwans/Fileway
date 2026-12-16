package fbhttp

import (
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"net/http"
	"time"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/ugreen"
	"github.com/gorilla/mux"
)

func ugreenVersion(video ugreen.Video, file ugreen.FileInformation) string {
	sum := sha256.Sum256([]byte(fmt.Sprintf("%d:%d:%d:%q:%d:%d:%d:%d:%d:%d:%q",
		video.LibraryID, video.ID, video.Type, video.CategoryID, file.Season, file.Episode, file.EpisodeID,
		file.FileID, file.Size, file.Duration, file.Path)))
	return hex.EncodeToString(sum[:])
}

func ugreenFindFile(files []ugreen.FileInformation, id, episodeID int64) (ugreen.FileInformation, bool) {
	var match ugreen.FileInformation
	found := false
	for _, file := range files {
		if id == 0 && len(files) != 1 || id != 0 && file.FileID != id || episodeID != 0 && episodeID != file.EpisodeID {
			continue
		}
		if found {
			return ugreen.FileInformation{}, false
		}
		match, found = file, true
	}
	return match, found
}

func ugreenChanged(w http.ResponseWriter) (int, error) {
	return writeCatalogError(w, http.StatusConflict, "watch_session_changed", "绿联片源或观看记录已变化，请重新打开详情", false)
}

// The upstream receipt identifies the edition only by path. Never treat a
// path shared by multiple files or episodes as proof for one of them.
func ugreenUniquePath(files []ugreen.FileInformation, path string) bool {
	count := 0
	for _, file := range files {
		if file.Path == path {
			count++
		}
	}
	return count == 1
}

// A stream URL never doubles as a progress credential. The independent session
// is valid only while its viewer/device-bound stream lease is current.
type ugreenWatchSession struct {
	lease                                 string
	expires                               time.Time
	libraryID, videoID, fileID, episodeID int64
	kind                                  int
	version                               string
	last                                  ugreen.PlayStatus
	sequence                              int64
}

// Called with control held. A new playback (including a legacy read-only
// client) retires the old writer across episodes and editions of this title.
func (s *ugreenService) beginWatch(lease string, expires time.Time, detail ugreen.MovieDetail, file ugreen.FileInformation, enabled bool) (string, error) {
	v := detail.Video
	for id, session := range s.sessions {
		if !time.Now().Before(session.expires) || session.libraryID == v.LibraryID && session.videoID == v.ID {
			delete(s.sessions, id)
		}
	}
	if !enabled {
		return "", nil
	}
	id, err := ugreenRandomID()
	if err != nil {
		return "", err
	}
	if s.sessions == nil {
		s.sessions = make(map[string]*ugreenWatchSession)
	}
	s.sessions[id] = &ugreenWatchSession{
		lease: lease, expires: expires, libraryID: v.LibraryID, videoID: v.ID, kind: v.Type,
		fileID: file.FileID, episodeID: file.EpisodeID, version: ugreenVersion(v, file), last: detail.PlayStatus,
	}
	return id, nil
}

func (s *ugreenWatchSession) match(detail ugreen.MovieDetail) (ugreen.FileInformation, bool) {
	file, ok := ugreenFindFile(detail.Files, s.fileID, s.episodeID)
	return file, ok && ugreenVersion(detail.Video, file) == s.version && ugreenUniquePath(detail.Files, file.Path)
}

var mediaUGreenProgressHandler = ugreenRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	var body struct {
		medialibrary.WatchEvent
		Position *int64 `json:"positionMs"`
	}
	if decodeMediaScanBody(w, r, &body) != nil || body.Sequence < 1 || body.Position == nil || *body.Position < 0 ||
		body.DurationMs == nil || *body.DurationMs <= 0 || *body.Position > *body.DurationMs ||
		body.Ended && *body.DurationMs-*body.Position > 2000 {
		return writeCatalogError(w, http.StatusBadRequest, "invalid_request", "播放进度无效", false)
	}
	event := body.WatchEvent
	event.PositionMs = *body.Position
	ctx, service := r.Context(), d.ugreen
	service.control.Lock()
	defer service.control.Unlock()
	id := mux.Vars(r)["session"]
	session := service.sessions[id]
	if session == nil {
		return ugreenChanged(w)
	}
	play, ok := service.playback(session.lease, d.user.ID, d.deviceSession)
	if !ok || event.Sequence <= session.sequence {
		return ugreenChanged(w)
	}
	client, err := service.clientFor(ctx, d)
	if err != nil {
		return ugreenError(w, err)
	}
	if revision, verified := service.capability(client, d.user.ID); !verified || play.Revision != revision {
		return ugreenChanged(w)
	}
	if err := client.CheckLibrary(ctx, play.LibraryID); err != nil {
		return ugreenError(w, err)
	}
	// Detect upstream version changes and playback on another device before
	// sending anything. The upstream API has no conditional write operation.
	current, err := client.Detail(ctx, play.VideoID, play.LibraryID, session.kind)
	if err != nil {
		return ugreenError(w, err)
	}
	file, ok := session.match(current)
	if !ok || current.PlayStatus != session.last || !time.Now().Before(play.ExpiresAt) {
		delete(service.sessions, id)
		return ugreenChanged(w)
	}
	if *event.DurationMs/1000 != file.Duration {
		return writeCatalogError(w, http.StatusBadRequest, "invalid_request", "播放时长与所选版本不符", false)
	}
	if providerPostCheck(d, true) != nil {
		return writeCatalogError(w, http.StatusForbidden, "forbidden", "当前账号无权访问绿联影视源", false)
	}
	seconds := event.PositionMs / 1000
	if event.Ended {
		seconds = file.Duration
	}
	writeErr := client.ReportSeconds(ctx, current.Video, file, seconds)
	// Read even after a failed response. An indeterminate write consumes the
	// session, so replaying a lost response can never issue a second POST.
	after, readErr := client.Detail(ctx, play.VideoID, play.LibraryID, session.kind)
	_, same := session.match(after)
	if writeErr != nil || readErr != nil || !same || !after.PlayStatus.HasCurrentPlayTime || after.PlayStatus.RecentlyPlayedFilePath != file.Path ||
		after.PlayStatus.CurrentPlayTime != seconds || providerPostCheck(d, true) != nil {
		delete(service.sessions, id)
		return writeCatalogError(w, http.StatusConflict, "write_outcome_unknown", "绿联进度尚未确认，请刷新详情核对", false)
	}
	session.last, session.sequence = after.PlayStatus, event.Sequence
	if event.Ended {
		delete(service.sessions, id)
	}
	return renderJSON(w, r, struct {
		Synced     bool  `json:"synced"`
		Sequence   int64 `json:"sequence"`
		PositionMs int64 `json:"positionMs"`
	}{true, event.Sequence, seconds * 1000})
})
