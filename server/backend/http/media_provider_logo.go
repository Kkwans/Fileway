package fbhttp

import (
	"bytes"
	"context"
	"fmt"
	"io/fs"
	"net/http"
	"time"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/mediaprovider"
)

// Existing provider matches may lack a persisted logo path. Their declared
// asset is resolved lazily with the current actor's provider-use grant; cached
// image bytes can be read by any currently authorized catalog viewer.
func serveTMDBLogo(w http.ResponseWriter, r *http.Request, d *data, library *medialibrary.Library, itemID, artID string, itemRevision int64,
	match *medialibrary.ProviderMatch, access *mediaItemAccess, check func() error, flights *previewCoordinator, misses *logoMissCache) (int, error) {
	if match == nil {
		return mediaAccessError(fs.ErrNotExist)
	}
	ctx := r.Context()
	key := fmt.Sprintf("media-logo/v1/%s/%s/%s/%d/%d", library.ID, itemID, artID, match.Revision, match.PolicyRevision)
	flightKey := key
	if match.Document.LogoPath == "" {
		flightKey = fmt.Sprintf("%s/actor/%d/device/%t", key, d.user.ID, d.deviceSession != "")
	}
	cache := d.store.MediaArtworkCache
	image, err := flights.Do(ctx, flightKey, func(ctx context.Context) ([]byte, error) {
		if cache != nil {
			if data, ok, err := cache.Load(ctx, key); err == nil && ok && len(data) > 0 && len(data) <= mediaArtworkBytes && http.DetectContentType(data) == "image/png" {
				return data, nil
			}
		}
		if misses.missing(key) {
			return nil, fs.ErrNotExist
		}
		path := match.Document.LogoPath
		if path == "" {
			if d.deviceSession != "" || d.store.MediaProviderVault == nil || d.store.TMDBHTTPClient == nil {
				return nil, fs.ErrNotExist
			}
			policy, err := d.store.MediaLibrary.GetLibraryMetadataPolicy(ctx, d.user.ID, library.ID)
			if err != nil || !policy.OnlineEnabled() {
				return nil, fs.ErrNotExist
			}
			fence, sealed, err := d.store.MediaLibrary.GetProviderCredentialForUse(ctx, d.user.ID, library.ID, policy.ConnectionID)
			if err != nil {
				return nil, err
			}
			if fence.PolicyRevision != match.PolicyRevision {
				return nil, medialibrary.ErrRevisionConflict
			}
			if err := check(); err != nil {
				return nil, err
			}
			credentialScope, err := medialibrary.ProviderCredentialContext(fence.ConnectionID)
			if err != nil {
				return nil, err
			}
			client := mediaprovider.NewTMDBClient(d.store.TMDBHTTPClient, func(context.Context) (string, error) {
				return d.store.MediaProviderVault.Open(credentialScope, sealed)
			})
			path, err = client.FetchLogoPath(ctx, mediaprovider.EntityRef{Provider: "tmdb", Kind: mediaprovider.Kind(match.Kind), ID: match.ExternalID}, policy.Language)
			if err != nil {
				return nil, err
			}
			current, err := d.store.MediaLibrary.CheckProviderUse(ctx, d.user.ID, library.ID, fence.ConnectionID)
			if err != nil {
				return nil, err
			}
			if *current != *fence {
				return nil, medialibrary.ErrRevisionConflict
			}
			if err := check(); err != nil {
				return nil, err
			}
			if path == "" {
				misses.remember(key)
				return nil, fs.ErrNotExist
			}
		}
		address, err := mediaprovider.CatalogArtworkURL(mediaprovider.Logo, path)
		if err != nil {
			return nil, err
		}
		image, err := fetchTMDBArtwork(ctx, d.store.TMDBHTTPClient, address)
		if err != nil {
			return nil, err
		}
		if http.DetectContentType(image) != "image/png" {
			return nil, fs.ErrInvalid
		}
		if err := check(); err != nil {
			return nil, err
		}
		if cache != nil {
			_ = cache.Store(ctx, key, image)
		}
		return image, nil
	})
	if checkErr := check(); checkErr != nil {
		return mediaAccessError(checkErr)
	}
	if err != nil {
		// A local logo stays usable when the optional provider image is absent.
		if loadItemMetadataAccess(ctx, d, library, itemID, access) == nil {
			page, pageErr := visibleArtwork(ctx, d, library, itemID, itemRevision, access, "", 100)
			if pageErr == nil {
				for _, local := range page.Items {
					if local.Status == "declared" && (local.Role == "logo" || local.Role == "clearlogo") {
						return serveLocalArtwork(w, r, d, library, itemID, local.ID)
					}
				}
			}
		}
		return mediaAccessError(fs.ErrNotExist)
	}
	w.Header().Set("Content-Type", "image/png")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	buffer := bytes.NewReader(image)
	reader := &artworkAuthorizedReadSeeker{artworkAuthorizedReader: &artworkAuthorizedReader{check: check, reader: buffer}, seeker: buffer}
	http.ServeContent(mediaServeWriter{w}, r, "", time.Time{}, reader)
	return 0, nil
}
