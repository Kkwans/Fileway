package fbhttp

import (
	"net/http"
	"time"

	"github.com/Kkwans/nas-file-browser/backend/ugreen"
	"github.com/gorilla/mux"
)

type ugreenAdmission struct {
	LeaseID    string     `json:"leaseId,omitempty"`
	Generation int64      `json:"leaseGeneration,omitempty"`
	ExpiresAt  time.Time  `json:"expiresAt"`
	RenewAfter *time.Time `json:"renewAfter,omitempty"`
}

func greenAdmission(id string, generation int64, expires time.Time) ugreenAdmission {
	renew := expires.Add(-2 * time.Minute)
	return ugreenAdmission{LeaseID: id, Generation: generation, ExpiresAt: expires, RenewAfter: &renew}
}

func (play ugreenPlayback) validate(r *http.Request, client *ugreen.Client) error {
	if err := client.CheckLibrary(r.Context(), play.LibraryID); err != nil {
		return err
	}
	detail, err := client.Detail(r.Context(), play.VideoID, play.LibraryID, play.Kind)
	if err != nil {
		return err
	}
	file, ok := ugreenFindFile(detail.Files, play.FileID, play.EpisodeID)
	if !ok || ugreenVersion(detail.Video, file) != play.Version {
		return &ugreen.APIError{Code: http.StatusConflict, Op: "playback"}
	}
	return nil
}

// Renewal is separate from watching. It never writes any upstream user state.
var mediaUGreenRenewHandler = ugreenRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	var body struct {
		OperationID string `json:"operationId"`
		Generation  int64  `json:"expectedLeaseGeneration"`
	}
	if decodeMediaScanBody(w, r, &body) != nil || !validScanID(body.OperationID) || body.Generation < 1 {
		return writeCatalogError(w, http.StatusBadRequest, "invalid_request", "续期请求无效", false)
	}
	service, id := d.ugreen, mux.Vars(r)["lease"]
	play, ok := service.playback(id, d.user.ID, d.deviceSession)
	if !ok || play.Version == "" {
		return ugreenChanged(w)
	}
	client, err := service.clientFor(r.Context(), d)
	if err != nil {
		return ugreenError(w, err)
	}
	if revision, _ := service.capability(client, d.user.ID); revision != play.Revision {
		return ugreenChanged(w)
	}
	if err := play.validate(r, client); err != nil {
		return ugreenError(w, err)
	}
	service.control.Lock()
	defer service.control.Unlock()
	play, ok = service.playback(id, d.user.ID, d.deviceSession)
	if !ok || providerPostCheck(d, true) != nil {
		return ugreenChanged(w)
	}
	if play.Generation == body.Generation+1 && play.LastRenew == body.OperationID {
		return renderJSON(w, r, greenAdmission(id, play.Generation, play.ExpiresAt))
	}
	if play.Generation != body.Generation || play.LastRenew == body.OperationID {
		return ugreenChanged(w)
	}
	play.Generation++
	play.LastRenew, play.ExpiresAt = body.OperationID, time.Now().Add(ugreenMediaLeaseTTL)
	service.mu.Lock()
	service.playbacks[id] = play
	service.mu.Unlock()
	for _, session := range service.sessions {
		if session.lease == id {
			session.expires = play.ExpiresAt
		}
	}
	return renderJSON(w, r, greenAdmission(id, play.Generation, play.ExpiresAt))
})

var mediaUGreenCloseHandler = ugreenRead(func(_ http.ResponseWriter, r *http.Request, d *data) (int, error) {
	service, id := d.ugreen, mux.Vars(r)["lease"]
	service.control.Lock()
	defer service.control.Unlock()
	if _, ok := service.playback(id, d.user.ID, d.deviceSession); ok {
		service.mu.Lock()
		delete(service.playbacks, id)
		service.mu.Unlock()
		for key, session := range service.sessions {
			if session.lease == id {
				delete(service.sessions, key)
			}
		}
	}
	return http.StatusNoContent, nil
})
