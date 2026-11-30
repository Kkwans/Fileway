package fbhttp

import (
	"context"
	"fmt"
	"net/http"
	"time"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/mediascan"
	"github.com/gorilla/mux"
	"golang.org/x/sync/errgroup"
)

const maxMediaDownloadPlanItems = 1000

type mediaDownloadPlanPosition struct {
	itemID, seasonID string
	seasonNumber     int
	episodeNumber    int
}

type mediaDownloadPlanEntry struct {
	ItemID          string `json:"itemId"`
	EditionID       string `json:"editionId"`
	VariantID       string `json:"variantId"`
	BindingID       string `json:"bindingId"`
	SourceFileID    string `json:"sourceFileId"`
	EditionName     string `json:"editionName"`
	IsDefault       bool   `json:"isDefault"`
	DisplayName     string `json:"displayName"`
	ContentType     string `json:"contentType"`
	Size            int64  `json:"size"`
	Modified        string `json:"modified"`
	Identity        string `json:"identity"`
	FileRevision    int64  `json:"fileRevision"`
	IdentityEpoch   int64  `json:"identityEpoch"`
	MappingRevision int64  `json:"mappingRevision"`
	WeakIdentity    bool   `json:"weakIdentity"`
	SeasonID        string `json:"seasonId,omitempty"`
	SeasonNumber    int    `json:"seasonNumber,omitempty"`
	EpisodeNumber   int    `json:"episodeNumber,omitempty"`
}

type mediaDownloadPlanResponse struct {
	WorkID string                   `json:"workId"`
	Items  []mediaDownloadPlanEntry `json:"items"`
}

var mediaDownloadPlanHandler = catalogLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	if !d.user.Perm.Download {
		return http.StatusForbidden, fmt.Errorf("没有下载影视文件的权限")
	}
	library, err := itemLibrary(r, d)
	if err != nil {
		return catalogError(w, err)
	}
	var body struct {
		SeasonID string `json:"seasonId"`
	}
	if err := deviceBody(w, r, &body); err != nil || len(body.SeasonID) > 128 {
		return http.StatusBadRequest, fmt.Errorf("下载计划请求无效")
	}
	itemID := mux.Vars(r)["itemId"]
	structure, err := d.store.MediaLibrary.GetItemStructure(r.Context(), d.user.ID, library.ID, itemID)
	if err != nil {
		return catalogError(w, err)
	}
	if structure.SupersededBy != "" || body.SeasonID != "" && structure.Kind != "series" {
		return catalogError(w, medialibrary.ErrNotFound)
	}
	positions, err := mediaDownloadPlanPositions(r.Context(), d, library.ID, itemID, structure, body.SeasonID)
	if err != nil {
		return catalogError(w, err)
	}
	results := make([]*mediaDownloadPlanEntry, len(positions))
	group, groupCtx := errgroup.WithContext(r.Context())
	group.SetLimit(4)
	for index, position := range positions {
		index, position := index, position
		group.Go(func() error {
			entry, err := mediaDownloadPlanEntryFor(groupCtx, d, library.ID, position)
			if err != nil {
				return err
			}
			results[index] = entry
			return nil
		})
	}
	if err := group.Wait(); err != nil {
		return catalogError(w, err)
	}
	items := make([]mediaDownloadPlanEntry, 0, len(results))
	for _, entry := range results {
		if entry != nil {
			items = append(items, *entry)
		}
	}
	return renderJSON(w, r, mediaDownloadPlanResponse{WorkID: itemID, Items: items})
})

func mediaDownloadPlanPositions(ctx context.Context, d *data, libraryID, itemID string, structure *medialibrary.ItemStructure, seasonID string) ([]mediaDownloadPlanPosition, error) {
	if structure.Kind != "series" {
		return []mediaDownloadPlanPosition{{itemID: itemID}}, nil
	}
	positions := make([]mediaDownloadPlanPosition, 0, 32)
	if seasonID != "" {
		season, err := d.store.MediaLibrary.GetItemStructure(ctx, d.user.ID, libraryID, seasonID)
		if err != nil {
			return nil, err
		}
		if season.Kind != "season" || season.SeriesID != itemID || season.SupersededBy != "" {
			return nil, medialibrary.ErrNotFound
		}
		episodes, err := listMediaDownloadEpisodes(ctx, d, libraryID, itemID, seasonID)
		if err != nil {
			return nil, err
		}
		return episodes, nil
	}
	var afterSeason *int
	for pageCount := 0; pageCount < 100; pageCount++ {
		page, err := d.store.MediaLibrary.ListStructureSeasons(ctx, d.user.ID, libraryID, itemID, afterSeason, 100)
		if err != nil {
			return nil, err
		}
		for _, season := range page.Items {
			current, err := d.store.MediaLibrary.GetItemStructure(ctx, d.user.ID, libraryID, season.SeasonID)
			if err != nil {
				return nil, err
			}
			if current.SupersededBy != "" {
				continue
			}
			episodes, err := listMediaDownloadEpisodes(ctx, d, libraryID, itemID, season.SeasonID)
			if err != nil {
				return nil, err
			}
			positions = append(positions, episodes...)
			if len(positions) > maxMediaDownloadPlanItems {
				return nil, fmt.Errorf("下载范围过大，请按季下载")
			}
		}
		if page.NextNumber == nil {
			return positions, nil
		}
		afterSeason = page.NextNumber
	}
	return nil, fmt.Errorf("剧集列表过长，请按季下载")
}

func listMediaDownloadEpisodes(ctx context.Context, d *data, libraryID, seriesID, seasonID string) ([]mediaDownloadPlanPosition, error) {
	positions := make([]mediaDownloadPlanPosition, 0, 32)
	var afterEpisode *int
	for pageCount := 0; pageCount < 100; pageCount++ {
		page, err := d.store.MediaLibrary.ListStructureEpisodes(ctx, d.user.ID, libraryID, seriesID, seasonID, afterEpisode, 100)
		if err != nil {
			return nil, err
		}
		for _, episode := range page.Items {
			structure, err := d.store.MediaLibrary.GetItemStructure(ctx, d.user.ID, libraryID, episode.EpisodeID)
			if err != nil {
				return nil, err
			}
			if structure.SupersededBy != "" {
				continue
			}
			positions = append(positions, mediaDownloadPlanPosition{
				itemID: episode.EpisodeID, seasonID: episode.SeasonID,
				seasonNumber: episode.SeasonNumber, episodeNumber: episode.EpisodeNumber,
			})
			if len(positions) > maxMediaDownloadPlanItems {
				return nil, fmt.Errorf("下载范围过大，请按季下载")
			}
		}
		if page.NextNumber == nil {
			return positions, nil
		}
		afterEpisode = page.NextNumber
	}
	return nil, fmt.Errorf("选集列表过长，请按季下载")
}

func mediaDownloadPlanEntryFor(ctx context.Context, d *data, libraryID string, position mediaDownloadPlanPosition) (*mediaDownloadPlanEntry, error) {
	variants, err := listMediaDownloadVariants(ctx, d, libraryID, position.itemID)
	if err != nil {
		return nil, err
	}
	if len(variants) == 0 {
		return nil, nil
	}
	ordered := make([]medialibrary.PlaybackVariant, 0, len(variants))
	for _, variant := range variants {
		if variant.IsDefault {
			ordered = append(ordered, variant)
		}
	}
	for _, variant := range variants {
		if !variant.IsDefault {
			ordered = append(ordered, variant)
		}
	}
	for _, variant := range ordered {
		inspection, err := inspectPlaybackBindings(ctx, d, libraryID, position.itemID, variant)
		if err != nil {
			return nil, err
		}
		if inspection.availability != "available" || inspection.evidence == nil || inspection.info == nil {
			continue
		}
		evidence, info := inspection.evidence, inspection.info
		return &mediaDownloadPlanEntry{
			ItemID: position.itemID, EditionID: evidence.EditionID, VariantID: evidence.VariantID,
			BindingID: evidence.BindingID, SourceFileID: evidence.SourceFileID,
			EditionName: variant.EditionName, IsDefault: variant.IsDefault,
			DisplayName: mediaDisplayName(evidence.Locator), ContentType: mediaContentType(evidence.Locator),
			Size: info.Size(), Modified: info.ModTime().UTC().Format(time.RFC3339Nano),
			Identity: mediaDownloadIdentity(info), FileRevision: evidence.FileRevision,
			IdentityEpoch: evidence.IdentityEpoch, MappingRevision: variant.MappingRevision,
			WeakIdentity: evidence.IdentityKind != string(mediascan.IdentityNative),
			SeasonID:     position.seasonID, SeasonNumber: position.seasonNumber, EpisodeNumber: position.episodeNumber,
		}, nil
	}
	return nil, nil
}

func listMediaDownloadVariants(ctx context.Context, d *data, libraryID, itemID string) ([]medialibrary.PlaybackVariant, error) {
	variants := make([]medialibrary.PlaybackVariant, 0, 4)
	after := ""
	for pageCount := 0; pageCount < 100; pageCount++ {
		page, err := d.store.MediaLibrary.ListPlaybackVariants(ctx, d.user.ID, libraryID, itemID, after, 100)
		if err != nil {
			return nil, err
		}
		variants = append(variants, page.Items...)
		if len(variants) > maxMediaDownloadPlanItems {
			return nil, fmt.Errorf("片源列表过长，请缩小下载范围")
		}
		if page.NextCursor == "" {
			return variants, nil
		}
		if page.NextCursor == after {
			return nil, medialibrary.ErrInvalid
		}
		after = page.NextCursor
	}
	return nil, fmt.Errorf("片源列表过长，请缩小下载范围")
}
