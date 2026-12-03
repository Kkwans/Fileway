package fbhttp

import (
	"context"
	"errors"
	"net/http"
	"path"
	"sort"
	"strings"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/mediametadata"
	"github.com/Kkwans/nas-file-browser/backend/mediascan"
	"github.com/Kkwans/nas-file-browser/backend/mediatools"
	"github.com/gorilla/mux"
)

type mediaIdentificationFile struct {
	Filename        string                         `json:"filename"`
	ParsedTitle     string                         `json:"parsedTitle"`
	Year            *int                           `json:"year,omitempty"`
	DirectoryTitle  string                         `json:"directoryTitle,omitempty"`
	DirectoryYear   *int                           `json:"directoryYear,omitempty"`
	DirectoryIssues []string                       `json:"directoryIssues,omitempty"`
	TypeHint        string                         `json:"typeHint"`
	ProviderIDs     []mediametadata.NameProviderID `json:"providerIds,omitempty"`
	SeasonEpisodes  []mediametadata.SeasonEpisode  `json:"seasonEpisodes,omitempty"`
	Absolute        []int                          `json:"absoluteEpisodes,omitempty"`
	Parts           []int                          `json:"parts,omitempty"`
	DateHint        string                         `json:"dateHint,omitempty"`
	State           string                         `json:"state"`
	Issues          []string                       `json:"issues,omitempty"`
	Ambiguities     []string                       `json:"ambiguities,omitempty"`
	Revision        int64                          `json:"revision"`
	Technical       *mediatools.MediaObservation   `json:"technical,omitempty"`
}

type mediaIdentificationResponse struct {
	Ref                 catalogRef                        `json:"ref"`
	Title               string                            `json:"title"`
	Aliases             []string                          `json:"aliases,omitempty"`
	Year                int                               `json:"year,omitempty"`
	YearScope           string                            `json:"yearScope,omitempty"`
	RequestedSeason     *int                              `json:"requestedSeason,omitempty"`
	SeasonYear          int                               `json:"seasonYear,omitempty"`
	ProtectedFields     []string                          `json:"protectedFields,omitempty"`
	StructureKind       string                            `json:"structureKind"`
	MatchState          string                            `json:"matchState"`
	StructureRevision   int64                             `json:"structureRevision"`
	ItemRevision        int64                             `json:"itemRevision"`
	UndoMatchRevision   int64                             `json:"undoMatchRevision,omitempty"`
	UndoMappingRevision string                            `json:"undoMappingRevision,omitempty"`
	ExternalIDs         []medialibrary.MetadataExternalID `json:"externalIds"`
	ExternalIDsCursor   string                            `json:"externalIdsNextCursor,omitempty"`
	File                *mediaIdentificationFile          `json:"file,omitempty"`
	incompleteEvidence  bool
}

var mediaIdentificationHandler = mediaLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	result, view, err := mediaIdentification(r, d)
	if err != nil {
		return catalogError(w, err)
	}
	if d.deviceSession == "" {
		revision, err := d.store.MediaLibrary.ProviderUndoRevision(r.Context(), d.user.ID, result.Ref.LibraryID, result.Ref.ItemID, result.StructureRevision)
		if err != nil && !errors.Is(err, medialibrary.ErrNotFound) && !errors.Is(err, medialibrary.ErrForbidden) {
			return catalogError(w, err)
		}
		result.UndoMatchRevision = revision
		mappingRevision, err := d.store.MediaLibrary.CurrentSeriesMappingRevision(r.Context(), d.user.ID, result.Ref.LibraryID, result.Ref.ItemID)
		if err != nil && !errors.Is(err, medialibrary.ErrNotFound) && !errors.Is(err, medialibrary.ErrForbidden) {
			return catalogError(w, err)
		}
		result.UndoMappingRevision = mappingRevision
	}
	if err := view.revalidateSources(r.Context()); err != nil {
		return catalogError(w, err)
	}
	return renderJSON(w, r, result)
})

func mediaIdentification(r *http.Request, d *data) (mediaIdentificationResponse, *catalogView, error) {
	library, err := itemLibrary(r, d)
	if err != nil {
		return mediaIdentificationResponse{}, nil, err
	}
	return identifyCatalogItem(r.Context(), d, library, mux.Vars(r)["itemId"])
}

func identifyCatalogItem(ctx context.Context, d *data, library *medialibrary.Library, itemID string) (mediaIdentificationResponse, *catalogView, error) {
	var result mediaIdentificationResponse
	detail, err := d.store.MediaLibrary.GetItemDetail(ctx, d.user.ID, library.ID, itemID)
	if err != nil {
		return result, nil, err
	}
	view := newCatalogView(d)
	access, visible, complete, _, err := view.itemAccess(ctx, library, &detail.Item, nil)
	if err != nil {
		return result, nil, err
	}
	if !complete {
		return result, nil, errCatalogWorkPending
	}
	if !visible {
		return result, nil, medialibrary.ErrNotFound
	}
	card, err := view.structureCard(ctx, library, itemID, access)
	if err != nil {
		return result, nil, err
	}
	if card.classificationIncomplete {
		return result, nil, errCatalogWorkPending
	}
	if card.Revision != detail.Item.Revision {
		return result, nil, medialibrary.ErrRevisionConflict
	}
	ids, err := visibleExternalIDs(ctx, d, library, itemID, card.Revision, &access.mediaItemAccess, "", 20)
	if err != nil {
		return result, nil, err
	}
	if access.budgetExhausted {
		return result, nil, errCatalogWorkPending
	}
	result = mediaIdentificationResponse{
		Ref: card.Ref, Title: card.Title, StructureKind: card.StructureKind, MatchState: card.MatchState,
		StructureRevision: card.structureRevision, ItemRevision: card.Revision,
		ExternalIDs: ids.Items, ExternalIDsCursor: ids.NextCursor,
		incompleteEvidence: access.metadataState == "restricted" || access.metadataState == "offline" || access.metadataState == "partial",
	}
	if card.Year != nil {
		result.Year = *card.Year
	}
	filtered, err := itemDetailFields(ctx, d, library, detail, &access.mediaItemAccess)
	if err != nil {
		return result, nil, err
	}
	result.incompleteEvidence = result.incompleteEvidence || access.metadataState == "restricted" || access.metadataState == "offline" || access.metadataState == "partial"
	for name, field := range filtered.Fields {
		if field.Locked || field.ExplicitClear {
			result.ProtectedFields = append(result.ProtectedFields, name)
		}
	}
	sort.Strings(result.ProtectedFields)
	if card.StructureKind == "series" {
		// A directory-derived year can belong to the season which generated
		// the local series, not to the series premiere. Only expose the season
		// association after authorizing that exact structure node.
		if year, ok := filtered.Fields["year"]; ok && year.Source == "filename" && result.Year > 0 {
			result.YearScope = "unresolved"
			season, err := d.store.MediaLibrary.GetSeriesFilenameYearContext(ctx, d.user.ID, library.ID, itemID)
			if err != nil {
				return result, nil, err
			}
			if season != nil {
				seasonItem, err := d.store.MediaLibrary.GetCatalogItem(ctx, d.user.ID, library.ID, season.SeasonID)
				if err != nil {
					return result, nil, err
				}
				seasonAccess, visible, complete, _, err := view.itemAccess(ctx, library, seasonItem, nil)
				if err != nil {
					return result, nil, err
				}
				if visible && complete {
					seasonCard, err := view.structureCard(ctx, library, season.SeasonID, seasonAccess)
					if err != nil {
						return result, nil, err
					}
					authorizedEvidence := 0
					for _, evidence := range season.Evidence {
						episode, err := d.store.MediaLibrary.GetCatalogItem(ctx, d.user.ID, library.ID, evidence.ItemID)
						if err != nil {
							return result, nil, err
						}
						episodeAccess, visible, complete, _, err := view.itemAccess(ctx, library, episode, nil)
						if err != nil {
							return result, nil, err
						}
						if visible && complete && episodeAccess.sourceFileID == evidence.SourceFileID &&
							episodeAccess.bindingID == evidence.BindingID && episodeAccess.proofEpoch == evidence.BindingEpoch {
							authorizedEvidence++
						}
						if authorizedEvidence >= 2 {
							break
						}
					}
					if !seasonCard.classificationIncomplete && seasonCard.StructureKind == "season" && authorizedEvidence >= 2 {
						result.YearScope, result.RequestedSeason, result.SeasonYear = "season", &season.Number, result.Year
					}
				}
			}
		} else if result.Year > 0 {
			result.YearScope = "work"
		}
		// Do not enumerate aliases from other descendants: their source may be
		// hidden. The selected source was independently authorized above and
		// is revalidated before this response is published.
		if len(access.sourceLocator) != 0 && (access.sourceState == mediascan.ReferenceAvailable || access.sourceState == mediascan.ReferenceUnverified) {
			alias := strings.TrimSpace(mediametadata.ParseName(path.Base(string(access.sourceLocator))).Title)
			if alias != "" && !strings.EqualFold(alias, result.Title) {
				result.Aliases = []string{alias}
			}
		}
	}
	// A container's accessible descendant proves visibility. Its filename
	// cannot supply the container's own candidate query or explicit IDs.
	leaf := detail.Item.Kind != "series" && detail.Item.Kind != "season"
	if leaf && access.sourceFileID != "" && access.sourceState != mediascan.ReferenceChanged {
		evidence, err := d.store.MediaLibrary.GetFileIdentification(ctx, d.user.ID, library.ID, access.sourceFileID, access.bindingID, access.proofEpoch)
		if err != nil && !errors.Is(err, medialibrary.ErrNotFound) {
			return result, nil, err
		}
		if evidence != nil {
			name := evidence.Name
			file := &mediaIdentificationFile{
				Filename: name.OriginalName, ParsedTitle: name.Title, Year: name.Year, TypeHint: name.TypeHint,
				ProviderIDs: name.ProviderIDs, SeasonEpisodes: name.SeasonEpisodes, Absolute: name.AbsoluteEpisodes, Parts: name.Parts,
				DateHint: name.DateHint, State: evidence.MatchState, Issues: evidence.Issues,
				Ambiguities: name.Ambiguities, Revision: evidence.Revision, Technical: evidence.Technical,
			}
			if name.Directory != nil {
				file.DirectoryTitle = name.Directory.Title
				file.DirectoryYear = name.Directory.Year
				file.DirectoryIssues = append([]string(nil), name.Directory.Ambiguities...)
			}
			result.File = file
		}
	}
	if err = view.revalidateSources(ctx); err != nil {
		return result, nil, err
	}
	if err = verifyCatalogCards(ctx, d, []catalogCard{card}); err != nil {
		return result, nil, err
	}
	return result, view, nil
}
