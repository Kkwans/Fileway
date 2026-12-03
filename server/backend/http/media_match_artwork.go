package fbhttp

import (
	"bytes"
	"context"
	"fmt"
	"io/fs"
	"net/http"
	"strconv"
	"time"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/mediaprovider"
	"github.com/gorilla/mux"
)

func mediaMatchArtworkHandler(permits chan struct{}) handleFunc {
	flights := newPreviewCoordinator()
	return providerConfig(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
		ctx := r.Context()
		if err := acquireArtworkPermit(ctx, permits); err != nil {
			return mediaAccessError(err)
		}
		defer func() { <-permits }()
		library, err := itemLibrary(r, d)
		if err != nil {
			return mediaAccessError(err)
		}
		vars := mux.Vars(r)
		itemID, setID, kind := vars["itemId"], vars["candidateSetId"], vars["kind"]
		externalID, err := strconv.ParseInt(vars["externalId"], 10, 64)
		if err != nil || externalID < 1 || strconv.FormatInt(externalID, 10) != vars["externalId"] {
			return mediaAccessError(fs.ErrInvalid)
		}
		store := d.store.MediaLibrary
		resolve := func(ctx context.Context) (*medialibrary.MatchCandidateArtwork, error) {
			return store.ResolveMatchCandidateArtwork(ctx, d.user.ID, library.ID, itemID, setID, kind, externalID)
		}
		asset, err := resolve(ctx)
		if err != nil {
			return mediaAccessError(err)
		}
		snapshot, err := beginCatalogSnapshot(ctx, d, library.ID)
		if err != nil {
			return mediaAccessError(err)
		}
		item, view, err := identifyCatalogItem(ctx, d, library, itemID)
		if err != nil {
			return mediaAccessError(err)
		}
		check := func() error {
			if err := verifyCatalogSnapshot(ctx, d, snapshot); err != nil {
				return err
			}
			if err := view.revalidateSources(ctx); err != nil {
				return err
			}
			current, err := resolve(ctx)
			if err != nil {
				return err
			}
			if *current != *asset || item.ItemRevision != current.ItemRevision || item.StructureRevision != current.StructureRevision {
				return medialibrary.ErrRevisionConflict
			}
			fence, _, err := store.GetProviderCredentialForUse(ctx, d.user.ID, library.ID, current.ConnectionID)
			if err != nil {
				return err
			}
			if fence.PolicyRevision != current.PolicyRevision {
				return medialibrary.ErrRevisionConflict
			}
			return nil
		}
		if err := check(); err != nil {
			return mediaAccessError(err)
		}
		address, err := mediaprovider.CatalogArtworkURL(mediaprovider.Poster, asset.PosterPath)
		if err != nil {
			return mediaAccessError(err)
		}
		key := fmt.Sprintf("media-match-artwork/v1/%s/%s/%s/%s/%d/%s", library.ID, itemID, setID, kind, externalID, address)
		cache := d.store.MediaArtworkCache
		image, err := flights.Do(ctx, key, func(ctx context.Context) ([]byte, error) {
			if cache != nil {
				if image, ok, err := cache.Load(ctx, key); err == nil && ok && len(image) > 0 && len(image) <= mediaArtworkBytes {
					return image, nil
				}
			}
			image, err := fetchTMDBArtwork(ctx, d.store.TMDBHTTPClient, address)
			if err == nil && cache != nil {
				_ = cache.Store(ctx, key, image)
			}
			return image, err
		})
		if checkErr := check(); checkErr != nil {
			return mediaAccessError(checkErr)
		}
		if err != nil {
			return writeCatalogError(w, http.StatusBadGateway, "artwork_unavailable", "暂时无法读取候选海报", true)
		}
		contentType := http.DetectContentType(image)
		if contentType != "image/jpeg" && contentType != "image/png" {
			return mediaAccessError(fs.ErrInvalid)
		}
		w.Header().Set("Cache-Control", "private, no-store")
		w.Header().Set("Content-Type", contentType)
		w.Header().Set("X-Content-Type-Options", "nosniff")
		buffer := bytes.NewReader(image)
		reader := &artworkAuthorizedReadSeeker{artworkAuthorizedReader: &artworkAuthorizedReader{check: check, reader: buffer}, seeker: buffer}
		http.ServeContent(mediaServeWriter{w}, r, "", time.Time{}, reader)
		return 0, nil
	})
}
