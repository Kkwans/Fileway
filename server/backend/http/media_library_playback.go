package fbhttp

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"net/http"
	"os"
	"sort"
	"strconv"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/mediascan"
	"github.com/gorilla/mux"
)

const mediaReadChunk = 256 << 10

type mediaVariantResponse struct {
	ItemID          string   `json:"itemId"`
	EditionID       string   `json:"editionId"`
	VariantID       string   `json:"variantId"`
	BindingID       string   `json:"bindingId"`
	SourceFileID    string   `json:"sourceFileId"`
	EditionName     string   `json:"editionName"`
	IsDefault       bool     `json:"isDefault"`
	SourceLabel     string   `json:"sourceLabel"`
	DisplayName     string   `json:"displayName"`
	ContentType     string   `json:"contentType"`
	Size            int64    `json:"size"`
	FileRevision    int64    `json:"fileRevision"`
	IdentityEpoch   int64    `json:"identityEpoch"`
	MappingRevision int64    `json:"mappingRevision"`
	WeakIdentity    bool     `json:"weakIdentity"`
	DurationSeconds *float64 `json:"durationSeconds"`
	Resolution      *string  `json:"resolution"`
	SourceKind      string   `json:"sourceKind,omitempty"`
	Availability    string   `json:"availability,omitempty"`
	ReasonCode      string   `json:"reasonCode,omitempty"`
	RecoveryAction  string   `json:"recoveryAction,omitempty"`
}

func variantResponse(item *medialibrary.PlaybackAccess, variant medialibrary.PlaybackVariant, info os.FileInfo) mediaVariantResponse {
	sourceLabel, _ := medialibrary.VariantSourceLabel(item.Locator)
	resolution, _ := medialibrary.VariantResolution(item.Locator)
	return mediaVariantResponse{ItemID: item.ItemID, EditionID: item.EditionID, VariantID: item.VariantID, BindingID: item.BindingID,
		SourceFileID: item.SourceFileID, EditionName: variant.EditionName, IsDefault: variant.IsDefault, SourceLabel: sourceLabel,
		DisplayName: mediaDisplayName(item.Locator), ContentType: mediaContentType(item.Locator), Size: info.Size(),
		FileRevision: item.FileRevision, IdentityEpoch: item.IdentityEpoch, MappingRevision: variant.MappingRevision,
		WeakIdentity: item.IdentityKind != string(mediascan.IdentityNative), Resolution: resolution,
		SourceKind: "server", Availability: "available"}
}

func unavailableVariantResponse(item *medialibrary.PlaybackAccess, variant medialibrary.PlaybackVariant, availability, reason, recovery string) mediaVariantResponse {
	sourceLabel, _ := medialibrary.VariantSourceLabel(item.Locator)
	resolution, _ := medialibrary.VariantResolution(item.Locator)
	return mediaVariantResponse{ItemID: item.ItemID, EditionID: item.EditionID, VariantID: item.VariantID, BindingID: item.BindingID,
		SourceFileID: item.SourceFileID, EditionName: variant.EditionName, IsDefault: variant.IsDefault, SourceLabel: sourceLabel,
		DisplayName: mediaDisplayName(item.Locator), ContentType: mediaContentType(item.Locator),
		FileRevision: item.FileRevision, IdentityEpoch: item.IdentityEpoch, MappingRevision: variant.MappingRevision,
		WeakIdentity: item.IdentityKind != string(mediascan.IdentityNative), Resolution: resolution,
		SourceKind: "server", Availability: availability, ReasonCode: reason, RecoveryAction: recovery}
}

type playbackBindingInspection struct {
	evidence                       *medialibrary.PlaybackAccess
	info                           os.FileInfo
	availability, reason, recovery string
}

func playbackSourceState(evidence *medialibrary.PlaybackAccess, err error) (string, string, string) {
	if evidence != nil && evidence.MissingSince != nil {
		return "missing", "file_missing", "rescan"
	}
	switch {
	case errors.Is(err, fs.ErrNotExist):
		return "missing", "file_missing", "rescan"
	case errors.Is(err, mediascan.ErrBindingChanged):
		return "changed", "binding_changed", "rescan"
	case errors.Is(err, mediascan.ErrBindingUnverified):
		return "unverified", "binding_unverified", "rescan"
	case errors.Is(err, fs.ErrPermission):
		return "denied", "permission_denied", "permission"
	default:
		return "unavailable", "source_unavailable", "retry"
	}
}

func inspectPlaybackBindings(ctx context.Context, d *data, libraryID, itemID string, variant medialibrary.PlaybackVariant) (playbackBindingInspection, error) {
	var unavailable *playbackBindingInspection
	after := ""
	for pageCount := 0; pageCount < 10; pageCount++ {
		page, err := d.store.MediaLibrary.ListPlaybackAccess(ctx, d.user.ID, libraryID, itemID, variant.EditionID, variant.VariantID, after, 100)
		if err != nil {
			return playbackBindingInspection{}, err
		}
		for i := range page.Items {
			evidence := &page.Items[i]
			access := mediaAccessContext{viewer: d.user.ID, session: d.deviceSession, playback: evidence}
			opened, err := access.openPlayback(ctx, d)
			if err != nil {
				if ctx.Err() != nil {
					return playbackBindingInspection{}, ctx.Err()
				}
				if unavailable == nil {
					availability, reason, recovery := playbackSourceState(evidence, err)
					unavailable = &playbackBindingInspection{evidence: evidence, availability: availability, reason: reason, recovery: recovery}
				}
				continue
			}
			info, _, stateErr := opened.State()
			_ = opened.Close()
			if stateErr == nil && info != nil {
				return playbackBindingInspection{evidence: evidence, info: info, availability: "available"}, nil
			}
			if unavailable == nil {
				availability, reason, recovery := playbackSourceState(evidence, stateErr)
				unavailable = &playbackBindingInspection{evidence: evidence, availability: availability, reason: reason, recovery: recovery}
			}
		}
		if page.NextCursor == "" {
			break
		}
		if page.NextCursor == after {
			return playbackBindingInspection{}, fs.ErrInvalid
		}
		after = page.NextCursor
	}
	if unavailable != nil {
		return *unavailable, nil
	}
	return playbackBindingInspection{}, fs.ErrNotExist
}

// First playable binding is selected only after proving live owner authority.
func firstPlayableBinding(ctx context.Context, d *data, libraryID, itemID string, variant medialibrary.PlaybackVariant) (*medialibrary.PlaybackAccess, os.FileInfo, error) {
	result, err := inspectPlaybackBindings(ctx, d, libraryID, itemID, variant)
	if err != nil {
		return nil, nil, err
	}
	if result.availability != "available" || result.evidence == nil || result.info == nil {
		return nil, nil, fs.ErrNotExist
	}
	return result.evidence, result.info, nil
}

var mediaVariantsHandler = mediaLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	library, err := itemLibrary(r, d)
	if err != nil {
		return mediaAccessError(err)
	}
	limit := 20
	if raw := r.URL.Query().Get("limit"); raw != "" {
		limit, err = strconv.Atoi(raw)
		if err != nil || limit < 1 || limit > 100 {
			return http.StatusBadRequest, fmt.Errorf("片源分页参数无效")
		}
	}
	includeUnavailable := false
	if raw := r.URL.Query().Get("includeUnavailable"); raw != "" {
		if raw != "true" && raw != "false" {
			return http.StatusBadRequest, fmt.Errorf("片源状态参数无效")
		}
		includeUnavailable = raw == "true"
	}
	for key := range r.URL.Query() {
		if key != "limit" && key != "cursor" && key != "includeUnavailable" {
			return http.StatusBadRequest, fmt.Errorf("片源查询参数无效")
		}
	}
	page, err := d.store.MediaLibrary.ListPlaybackVariants(r.Context(), d.user.ID, library.ID, mux.Vars(r)["itemId"], r.URL.Query().Get("cursor"), limit)
	if err != nil {
		return mediaLibraryError(err)
	}
	results := make([]mediaVariantResponse, 0, len(page.Items))
	for _, variant := range page.Items {
		inspection, err := inspectPlaybackBindings(r.Context(), d, library.ID, mux.Vars(r)["itemId"], variant)
		if err == nil && inspection.availability == "available" {
			results = append(results, variantResponse(inspection.evidence, variant, inspection.info))
		} else if err == nil && includeUnavailable {
			results = append(results, unavailableVariantResponse(inspection.evidence, variant,
				inspection.availability, inspection.reason, inspection.recovery))
		}
		if r.Context().Err() != nil {
			return mediaAccessError(r.Context().Err())
		}
	}
	if r.URL.Query().Get("cursor") == "" && page.NextCursor == "" && len(results) > 1 {
		rankResolution := func(label *string) int {
			if label == nil {
				return 0
			}
			switch *label {
			case "4K":
				return 2160
			case "1080P":
				return 1080
			case "720P":
				return 720
			case "480P":
				return 480
			default:
				return 0
			}
		}
		sort.SliceStable(results, func(i, j int) bool {
			a, b := results[i], results[j]
			aAvail, bAvail := a.Availability == "available", b.Availability == "available"
			if aAvail != bAvail {
				return aAvail
			}
			aLocal, bLocal := a.SourceLabel == "本地来源", b.SourceLabel == "本地来源"
			if aLocal != bLocal {
				return aLocal
			}
			aRank, bRank := rankResolution(a.Resolution), rankResolution(b.Resolution)
			if aRank != bRank {
				return aRank > bRank
			}
			if a.Size != b.Size {
				return a.Size > b.Size
			}
			if a.IsDefault != b.IsDefault {
				return a.IsDefault
			}
			return a.VariantID < b.VariantID
		})
		for i := range results {
			results[i].IsDefault = i == 0 && results[i].Availability == "available"
		}
	}
	return renderJSON(w, r, struct {
		Items      []mediaVariantResponse `json:"items"`
		NextCursor string                 `json:"nextCursor,omitempty"`
	}{results, page.NextCursor})
})

func decodeSeriesPlaybackOrder(raw json.RawMessage, itemID string) (medialibrary.SeriesPlaybackOrder, bool) {
	var body struct {
		SeriesID                string `json:"seriesId"`
		SeasonID                string `json:"seasonId"`
		EpisodeID               string `json:"episodeId"`
		OrderID                 string `json:"orderId"`
		OrderRevision           int64  `json:"orderRevision"`
		SeriesStructureRevision int64  `json:"seriesStructureRevision"`
		SeasonNumber            *int   `json:"seasonNumber"`
		EpisodeNumber           *int   `json:"episodeNumber"`
	}
	reader := json.NewDecoder(bytes.NewReader(raw))
	reader.DisallowUnknownFields()
	if reader.Decode(&body) != nil || body.SeasonNumber == nil || body.EpisodeNumber == nil {
		return medialibrary.SeriesPlaybackOrder{}, false
	}
	order := medialibrary.SeriesPlaybackOrder{
		SeriesID: body.SeriesID, SeasonID: body.SeasonID, EpisodeID: body.EpisodeID, OrderID: body.OrderID,
		OrderRevision: body.OrderRevision, SeriesStructureRevision: body.SeriesStructureRevision,
		SeasonNumber: *body.SeasonNumber, EpisodeNumber: *body.EpisodeNumber,
	}
	return order, order.ValidForEpisode(itemID)
}

func mediaPlaybackResolutionHandler(leases *mediaPlaybackLeases) handleFunc {
	return mediaLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
		library, err := itemLibrary(r, d)
		if err != nil {
			return mediaAccessError(err)
		}
		var body struct {
			EditionID        string          `json:"editionId"`
			VariantID        string          `json:"variantId"`
			BindingID        string          `json:"bindingId"`
			WatchProgress    bool            `json:"watchProgress,omitempty"`
			FromStart        bool            `json:"fromStart,omitempty"`
			ContinueRevision string          `json:"continueRevision,omitempty"`
			SeriesOrder      json.RawMessage `json:"seriesOrder,omitempty"`
		}
		if err := deviceBody(w, r, &body); err != nil || body.EditionID == "" || body.VariantID == "" || body.BindingID == "" ||
			body.ContinueRevision != "" && (!body.WatchProgress || !validContinueRevision(body.ContinueRevision)) {
			return http.StatusBadRequest, fmt.Errorf("播放请求无效")
		}
		itemID := mux.Vars(r)["itemId"]
		var seriesOrder *medialibrary.SeriesPlaybackOrder
		if body.SeriesOrder != nil {
			order, ok := decodeSeriesPlaybackOrder(body.SeriesOrder, itemID)
			if !ok || body.ContinueRevision == "" || !body.WatchProgress {
				return http.StatusBadRequest, fmt.Errorf("剧集播放请求无效")
			}
			seriesOrder = &order
		}
		evidence, err := d.store.MediaLibrary.ResolvePlayback(r.Context(), d.user.ID, library.ID, itemID, body.EditionID, body.VariantID, body.BindingID)
		if err != nil {
			return mediaAccessError(err)
		}
		weak := evidence.IdentityKind != string(mediascan.IdentityNative)
		if body.ContinueRevision != "" && weak {
			return mediaAccessError(fs.ErrPermission)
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
			return http.StatusServiceUnavailable, fmt.Errorf("播放服务繁忙，请稍后重试")
		}
		var progress *medialibrary.WatchProgress
		if body.WatchProgress && !weak {
			var state medialibrary.WatchProgress
			var err error
			if seriesOrder != nil {
				state, err = d.store.MediaLibrary.BeginSeriesWatchProgress(r.Context(), evidence, stamp, admission.SessionID, body.FromStart, body.ContinueRevision, *seriesOrder)
			} else {
				state, err = d.store.MediaLibrary.BeginWatchProgress(r.Context(), evidence, stamp, admission.SessionID, body.FromStart, body.ContinueRevision)
			}
			if err != nil {
				if lease := leases.session(admission.SessionID, d.user.ID, d.deviceSession); lease != nil {
					leases.revoke(lease)
				}
				if seriesOrder != nil && errors.Is(err, medialibrary.ErrSeriesPlaybackOrderChanged) {
					return writeCatalogError(w, http.StatusConflict, "series_order_changed", "剧集顺序已变化，未开始播放，请刷新后重试", true)
				}
				if body.ContinueRevision != "" && errors.Is(err, medialibrary.ErrRevisionConflict) {
					return writeCatalogError(w, http.StatusConflict, "watch_checkpoint_changed", "续播进度已更新，请刷新", true)
				}
				return mediaAccessError(err)
			}
			progress = &state
		}
		// Opted-in clients use the checkpoint below for this exact native
		// timeline. The existing same-session lease contract stays compatible.
		endpoint := "/api/media-library/v1/streams/" + admission.LeaseID + "/original"
		return renderJSON(w, r, struct {
			ItemID                     string                      `json:"itemId"`
			EditionID                  string                      `json:"editionId"`
			VariantID                  string                      `json:"variantId"`
			SourceFileID               string                      `json:"sourceFileId"`
			FileRevision               int64                       `json:"fileRevision"`
			IdentityEpoch              int64                       `json:"identityEpoch"`
			WeakIdentity               bool                        `json:"weakIdentity"`
			CanResumeAcrossOpen        bool                        `json:"canResumeAcrossOpen"`
			ResumeRequiresSameRevision bool                        `json:"resumeRequiresSameRevision"`
			DisplayName                string                      `json:"displayName"`
			ContentType                string                      `json:"contentType"`
			Size                       int64                       `json:"size"`
			DurationSeconds            *float64                    `json:"durationSeconds"`
			Resolution                 *string                     `json:"resolution"`
			RangeSupported             bool                        `json:"rangeSupported"`
			URL                        string                      `json:"url"`
			Endpoint                   string                      `json:"endpoint"`
			WatchProgress              *medialibrary.WatchProgress `json:"watchProgress,omitempty"`
			mediaAdmission
		}{evidence.ItemID, evidence.EditionID, evidence.VariantID, evidence.SourceFileID, evidence.FileRevision, evidence.IdentityEpoch, weak, false, true,
			mediaDisplayName(evidence.Locator), mediaContentType(evidence.Locator), info.Size(), nil, nil, true,
			d.server.BaseURL + endpoint, endpoint, progress, admission})
	})
}

type mediaAuthorizedReadSeeker struct {
	ctx    context.Context
	d      *data
	leases *mediaPlaybackLeases
	lease  *mediaPlaybackLease
	reader *io.SectionReader
}

// ServeContent uses io.CopyN. Offering a bounded buffer here avoids thousands
// of small authorization round trips for ordinary high-bitrate media while
// still rechecking before every chunk returned by the reader.
type mediaServeWriter struct{ http.ResponseWriter }
type mediaWriterOnly struct{ io.Writer }

func (writer mediaServeWriter) ReadFrom(source io.Reader) (int64, error) {
	return io.CopyBuffer(mediaWriterOnly{writer.ResponseWriter}, source, make([]byte, mediaReadChunk))
}

func checkMediaPlayback(ctx context.Context, d *data, leases *mediaPlaybackLeases, lease *mediaPlaybackLease) error {
	if !leases.active(lease) {
		return fs.ErrPermission
	}
	current, err := lease.access.openPlayback(ctx, d)
	if err != nil {
		if ctx.Err() == nil && !errors.Is(err, errMediaRequestExpired) {
			leases.revoke(lease)
		}
		return err
	}
	err = sameOpenMedia(lease.held, current, lease.stamp, lease.info)
	_ = current.Close()
	if err != nil {
		leases.revoke(lease)
		return err
	}
	return ctx.Err()
}

func (reader *mediaAuthorizedReadSeeker) Read(p []byte) (int, error) {
	if len(p) > mediaReadChunk {
		p = p[:mediaReadChunk]
	}
	if err := checkMediaPlayback(reader.ctx, reader.d, reader.leases, reader.lease); err != nil {
		return 0, err
	}
	n, err := reader.reader.Read(p)
	if err := reader.ctx.Err(); err != nil {
		return 0, err
	}
	if !reader.leases.active(reader.lease) {
		return 0, fs.ErrPermission
	}
	return n, err
}

func (reader *mediaAuthorizedReadSeeker) Seek(offset int64, whence int) (int64, error) {
	return reader.reader.Seek(offset, whence)
}

func mediaPlaybackStreamHandler(leases *mediaPlaybackLeases) handleFunc {
	return mediaLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
		lease, err := leases.admit(mux.Vars(r)["lease"], d.user.ID, d.deviceSession)
		if err != nil {
			if errors.Is(err, errMediaReadersBusy) {
				return http.StatusServiceUnavailable, err
			}
			return mediaAccessError(err)
		}
		defer leases.release(lease)
		if err := checkMediaPlayback(r.Context(), d, leases, lease); err != nil {
			return mediaAccessError(err)
		}
		evidence := lease.access.playback
		w.Header().Set("ETag", `"`+lease.id+`"`)
		w.Header().Set("Content-Type", mediaContentType(evidence.Locator))
		w.Header().Set("X-Content-Type-Options", "nosniff")
		reader := &mediaAuthorizedReadSeeker{ctx: r.Context(), d: d, leases: leases, lease: lease, reader: io.NewSectionReader(lease.held.File, 0, lease.info.Size())}
		http.ServeContent(mediaServeWriter{w}, r, "", lease.info.ModTime(), reader)
		return 0, nil
	})
}

var _ io.ReadSeeker = (*mediaAuthorizedReadSeeker)(nil)
