package fbhttp

import (
	"errors"
	"fmt"
	"net/http"
	"os"
	"strconv"
	"time"

	"github.com/Kkwans/nas-file-browser/backend/mediascan"
	"github.com/Kkwans/nas-file-browser/backend/playback"
	"github.com/gorilla/mux"
)

const maxMediaDownloadProgressMs = int64(30 * 24 * time.Hour / time.Millisecond)

type mediaDownloadResolution struct {
	ItemID         string `json:"itemId"`
	EditionID      string `json:"editionId"`
	VariantID      string `json:"variantId"`
	BindingID      string `json:"bindingId"`
	SourceFileID   string `json:"sourceFileId"`
	FileRevision   int64  `json:"fileRevision"`
	IdentityEpoch  int64  `json:"identityEpoch"`
	WeakIdentity   bool   `json:"weakIdentity"`
	DisplayName    string `json:"displayName"`
	ContentType    string `json:"contentType"`
	Size           int64  `json:"size"`
	Modified       string `json:"modified"`
	Identity       string `json:"identity"`
	RangeSupported bool   `json:"rangeSupported"`
	URL            string `json:"url"`
	Endpoint       string `json:"endpoint"`
	mediaAdmission
}

func mediaDownloadIdentity(info os.FileInfo) string {
	return "v1:" + strconv.FormatInt(info.Size(), 10) + ":" + strconv.FormatInt(info.ModTime().UnixNano(), 10)
}

func mediaDownloadResolutionHandler(leases *mediaPlaybackLeases) handleFunc {
	return mediaLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
		if !d.user.Perm.Download {
			return http.StatusForbidden, fmt.Errorf("没有下载影视文件的权限")
		}
		library, err := itemLibrary(r, d)
		if err != nil {
			return mediaAccessError(err)
		}
		var body struct {
			EditionID string `json:"editionId"`
			VariantID string `json:"variantId"`
			BindingID string `json:"bindingId"`
		}
		if err := deviceBody(w, r, &body); err != nil || body.EditionID == "" || body.VariantID == "" || body.BindingID == "" {
			return http.StatusBadRequest, fmt.Errorf("下载请求无效")
		}
		evidence, err := d.store.MediaLibrary.ResolvePlayback(r.Context(), d.user.ID, library.ID, mux.Vars(r)["itemId"], body.EditionID, body.VariantID, body.BindingID)
		if err != nil {
			return mediaAccessError(err)
		}
		access := mediaAccessContext{viewer: d.user.ID, session: d.deviceSession, playback: evidence}
		file, err := access.openPlayback(r.Context(), d)
		if err != nil {
			return mediaAccessError(err)
		}
		info, stamp, err := file.State()
		if err != nil || info == nil {
			_ = file.Close()
			return mediaAccessError(err)
		}
		admission, err := leases.create(access, file, info, stamp)
		if err != nil {
			_ = file.Close()
			return http.StatusServiceUnavailable, fmt.Errorf("下载服务繁忙，请稍后重试")
		}
		endpoint := "/api/media-library/v1/streams/" + admission.LeaseID + "/original"
		return renderJSON(w, r, mediaDownloadResolution{
			ItemID: evidence.ItemID, EditionID: evidence.EditionID, VariantID: evidence.VariantID,
			BindingID: evidence.BindingID, SourceFileID: evidence.SourceFileID,
			FileRevision: evidence.FileRevision, IdentityEpoch: evidence.IdentityEpoch,
			WeakIdentity: evidence.IdentityKind != string(mediascan.IdentityNative),
			DisplayName:  mediaDisplayName(evidence.Locator), ContentType: mediaContentType(evidence.Locator),
			Size: info.Size(), Modified: info.ModTime().UTC().Format(time.RFC3339Nano),
			Identity: mediaDownloadIdentity(info), RangeSupported: true,
			URL: d.server.BaseURL + endpoint, Endpoint: endpoint, mediaAdmission: admission,
		})
	})
}

type mediaDownloadProgressResponse struct {
	Identity   string `json:"identity"`
	PositionMs int64  `json:"positionMs"`
	DurationMs int64  `json:"durationMs"`
	UpdatedAt  int64  `json:"updatedAt"`
	Exists     bool   `json:"exists"`
}

func mediaDownloadProgressHandler() handleFunc {
	return mediaLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
		if !d.user.Perm.Download {
			return http.StatusForbidden, fmt.Errorf("没有下载影视文件的权限")
		}
		library, err := itemLibrary(r, d)
		if err != nil {
			return mediaAccessError(err)
		}
		editionID, variantID, bindingID := r.URL.Query().Get("editionId"), r.URL.Query().Get("variantId"), r.URL.Query().Get("bindingId")
		if editionID == "" || variantID == "" || bindingID == "" {
			return http.StatusBadRequest, fmt.Errorf("下载进度请求无效")
		}
		evidence, err := d.store.MediaLibrary.ResolvePlayback(r.Context(), d.user.ID, library.ID, mux.Vars(r)["itemId"], editionID, variantID, bindingID)
		if err != nil {
			return mediaAccessError(err)
		}
		access := mediaAccessContext{viewer: d.user.ID, session: d.deviceSession, playback: evidence}
		file, err := access.openPlayback(r.Context(), d)
		if err != nil {
			return mediaAccessError(err)
		}
		info, _, err := file.State()
		_ = file.Close()
		if err != nil || info == nil {
			return mediaAccessError(err)
		}
		identity := mediaDownloadIdentity(info)
		entry, err := d.store.Playback.Get(d.user.ID, string(evidence.Locator), identity)
		if err != nil && !errors.Is(err, playback.ErrNotExist) {
			return http.StatusInternalServerError, err
		}
		if r.Method == http.MethodPut {
			var body struct {
				Identity   string `json:"identity"`
				PositionMs int64  `json:"positionMs"`
				DurationMs int64  `json:"durationMs"`
			}
			if err := deviceBody(w, r, &body); err != nil || body.Identity == "" ||
				body.PositionMs < 0 || body.DurationMs < 0 || body.PositionMs > maxMediaDownloadProgressMs || body.DurationMs > maxMediaDownloadProgressMs ||
				body.DurationMs > 0 && body.PositionMs > body.DurationMs {
				return http.StatusBadRequest, fmt.Errorf("下载进度参数无效")
			}
			if body.Identity != identity {
				return http.StatusConflict, fmt.Errorf("影视源文件已变化，请重新下载")
			}
			if err := d.store.MediaLibrary.RecordExternalPlayback(r.Context(), d.user.ID, evidence.Locator, identity, body.PositionMs, body.DurationMs); err != nil {
				return catalogError(w, err)
			}
			entry, err = d.store.Playback.Save(d.user.ID, string(evidence.Locator), identity,
				float64(body.PositionMs)/1000, float64(body.DurationMs)/1000)
			if err != nil {
				return http.StatusInternalServerError, err
			}
		}
		response := mediaDownloadProgressResponse{Identity: identity, Exists: entry != nil}
		if entry != nil {
			response.PositionMs = int64(entry.Position * 1000)
			response.DurationMs = int64(entry.Duration * 1000)
			response.UpdatedAt = entry.UpdatedAt
		}
		return renderJSON(w, r, response)
	})
}
