package fbhttp

import (
	"context"
	"errors"
	"fmt"
	"io/fs"
	"net/http"
	"strconv"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/mediascan"
	"github.com/gorilla/mux"
)

type catalogCollectionRef struct {
	LibraryID    string `json:"libraryId"`
	CollectionID string `json:"collectionId"`
}

type catalogCollection struct {
	Ref       catalogCollectionRef `json:"ref"`
	Name      string               `json:"name"`
	Preview   []catalogCard        `json:"preview"`
	ItemCount int                  `json:"itemCount,omitempty"`
}

type catalogCollectionPage struct {
	Items      []catalogCollection `json:"items"`
	NextCursor string              `json:"nextCursor,omitempty"`
	HasMore    bool                `json:"hasMore"`
	PageState  string              `json:"pageState"`
	Revision   string              `json:"revision"`
}

func (v *catalogView) collectionSourceAllowed(ctx context.Context, library *medialibrary.Library, inputID, itemID string) (bool, error) {
	if inputID == "" {
		revision, _, superseded, err := v.d.store.MediaLibrary.GetBrowseItemFence(ctx, v.d.user.ID, library.ID, itemID)
		if err != nil || superseded {
			return false, err
		}
		match, err := v.d.store.MediaLibrary.VisibleProviderMatch(ctx, v.d.user.ID, library.ID, itemID, revision)
		if err != nil || match == nil {
			return false, err
		}
		structure, err := v.d.store.MediaLibrary.GetItemStructure(ctx, v.d.user.ID, library.ID, itemID)
		if err != nil {
			return false, err
		}
		if structure.Kind == "series" || structure.Kind == "season" {
			seriesID, seasonID := itemID, ""
			if structure.Kind == "season" {
				seriesID, seasonID = structure.SeriesID, itemID
			}
			_, visible, complete, _, err := v.containerAccess(ctx, library, itemID, seriesID, seasonID, nil)
			return visible && complete, err
		}
		_, visible, complete, _, err := v.leafAccess(ctx, library, itemID, "")
		return visible && complete, err
	}
	entry, err := v.d.store.MediaLibrary.GetItemMetadataSourceAccess(ctx, v.d.user.ID, library.ID, itemID, inputID)
	if err != nil {
		if errors.Is(err, medialibrary.ErrNotFound) {
			return false, nil
		}
		return false, err
	}
	state, allowed, err := v.checkMetadata(ctx, library, *entry)
	if err != nil {
		if errors.Is(err, medialibrary.ErrNotFound) || errors.Is(err, fs.ErrPermission) || errors.Is(err, mediascan.ErrBindingChanged) || errors.Is(err, mediascan.ErrBindingUnverified) {
			return false, nil
		}
		return false, err
	}
	return allowed && state != mediascan.ReferenceReplaced, nil
}

func (v *catalogView) collectionAllowed(ctx context.Context, library *medialibrary.Library, candidate medialibrary.CollectionCandidate, afterInput, afterItem string) (bool, string, string, string, error) {
	for {
		if v.budget.remaining <= catalogContinuationReserve {
			return false, afterInput, afterItem, "", errCatalogWorkPending
		}
		page, err := v.d.store.MediaLibrary.ListCollectionSources(ctx, v.d.user.ID, candidate, afterInput, afterItem, 100)
		if err != nil {
			return false, afterInput, afterItem, "", err
		}
		for _, source := range page.Items {
			if !v.budget.take() {
				return false, afterInput, afterItem, "", errCatalogWorkPending
			}
			afterInput, afterItem = source.InputID, source.ItemID
			allowed, err := v.collectionSourceAllowed(ctx, library, source.InputID, source.ItemID)
			if err != nil {
				return false, afterInput, afterItem, "", err
			}
			if allowed {
				return true, afterInput, afterItem, source.Name, nil
			}
		}
		if !page.HasMore {
			return false, "", "", "", nil
		}
		last := page.Items[len(page.Items)-1]
		afterInput, afterItem = last.InputID, last.ItemID
	}
}

func (v *catalogView) projectCollectionWork(ctx context.Context, library *medialibrary.Library, collection medialibrary.CollectionCandidate, work medialibrary.BrowseCandidate) (catalogCard, bool, error) {
	after := ""
	for {
		page, err := v.d.store.MediaLibrary.ListCollectionWorkSources(ctx, v.d.user.ID, collection, work.ID, after, 50)
		if err != nil {
			return catalogCard{}, false, err
		}
		for _, source := range page.Items {
			if !v.budget.take() {
				return catalogCard{}, false, errCatalogWorkPending
			}
			allowed, err := v.collectionSourceAllowed(ctx, library, source.InputID, source.ItemID)
			if err != nil {
				return catalogCard{}, false, err
			}
			if allowed {
				return v.projectPersonWork(ctx, library, work)
			}
			after = source.InputID
		}
		if !page.HasMore {
			return catalogCard{}, false, nil
		}
	}
}

var mediaCatalogCollectionsHandler = catalogLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	query, libraryID, limit, err := parsePersonSearchRequest(r)
	if err != nil {
		return catalogError(w, err)
	}
	snapshot, err := beginCatalogSnapshot(r.Context(), d, libraryID)
	if err != nil {
		return catalogError(w, err)
	}
	cursorKey := fmt.Sprintf("collections:v2:%q:%q:%d", libraryID, query, limit)
	cursor, err := newCatalogCursor(d, snapshot, cursorKey, r.URL.Query().Get("cursor"))
	if err != nil {
		return catalogError(w, err)
	}
	view := newCatalogView(d)
	page := catalogCollectionPage{Items: make([]catalogCollection, 0, limit), PageState: "ready"}
	for {
		if view.budget.remaining <= 0 {
			page.PageState, page.HasMore = "partial", true
			break
		}
		candidates, err := d.store.MediaLibrary.ListCollectionCandidates(r.Context(), d.user.ID, medialibrary.CollectionCandidateOptions{
			LibraryID: libraryID, OnlyOwned: mediaSharingDisabled(d), Query: query, AfterLibrary: cursor.AfterLibrary, AfterName: cursor.AfterName,
			AfterExternal: cursor.AfterExternal, Limit: 1,
		})
		if err != nil {
			return catalogError(w, err)
		}
		if len(candidates.Items) == 0 {
			break
		}
		candidate := candidates.Items[0]
		if !view.budget.take() {
			page.PageState, page.HasMore = "deferred", true
			break
		}
		library, err := d.store.MediaLibrary.GetLibrary(r.Context(), d.user.ID, candidate.LibraryID)
		if err != nil {
			return catalogError(w, err)
		}
		if !mediaLibraryAccessAllowed(d, library) {
			return catalogError(w, medialibrary.ErrNotFound)
		}
		if cursor.Pending != nil && (cursor.Pending.ItemID != candidate.ID || cursor.Pending.FileID != candidate.LibraryID) {
			return catalogError(w, errCatalogCursorStale)
		}
		if cursor.Pending == nil {
			cursor.Pending = &catalogVisibilityCursor{ItemID: candidate.ID, FileID: candidate.LibraryID}
		}
		allowed := cursor.Pending.CollectionAuthorized
		if !allowed {
			var nextInput, nextItem, name string
			allowed, nextInput, nextItem, name, err = view.collectionAllowed(r.Context(), library, candidate,
				cursor.Pending.CollectionAfterInput, cursor.Pending.CollectionAfterItem)
			if err != nil {
				if errors.Is(err, errCatalogWorkPending) {
					cursor.Pending.CollectionAfterInput, cursor.Pending.CollectionAfterItem = nextInput, nextItem
					page.PageState, page.HasMore = "deferred", true
					break
				}
				return catalogError(w, err)
			}
			cursor.Pending.CollectionAuthorized = allowed
			cursor.Pending.CollectionAllowedInput, cursor.Pending.CollectionAllowedItem = nextInput, nextItem
			cursor.Pending.CollectionAllowedName = name
		} else {
			allowed, err = view.collectionSourceAllowed(r.Context(), library, cursor.Pending.CollectionAllowedInput, cursor.Pending.CollectionAllowedItem)
			if err != nil {
				return catalogError(w, err)
			}
			cursor.Pending.CollectionAuthorized = allowed
		}
		preview := make([]catalogCard, 0, 3)
		itemCount := 0
		if allowed {
			after := ""
			for {
				works, err := d.store.MediaLibrary.ListCollectionWorkCandidates(r.Context(), d.user.ID, candidate, after, 32)
				if err != nil {
					return catalogError(w, err)
				}
				if len(works.Items) == 0 {
					break
				}
				for _, work := range works.Items {
					if !view.budget.take() {
						page.PageState, page.HasMore = "deferred", true
						break
					}
					card, visible, err := view.projectCollectionWork(r.Context(), library, candidate, work)
					if err != nil {
						if errors.Is(err, errCatalogWorkPending) {
							page.PageState, page.HasMore = "deferred", true
							break
						}
						return catalogError(w, err)
					}
					if visible {
						itemCount++
						if len(preview) < 3 {
							preview = append(preview, card)
						}
					}
				}
				if page.HasMore || !works.HasMore {
					break
				}
				after = works.Items[len(works.Items)-1].ID
			}
		}
		if page.HasMore {
			break
		}
		if len(preview) != 0 {
			if len(page.Items) == limit {
				page.HasMore = true
				break
			}
			page.Items = append(page.Items, catalogCollection{
				Ref:  catalogCollectionRef{LibraryID: candidate.LibraryID, CollectionID: candidate.ID},
				Name: cursor.Pending.CollectionAllowedName, Preview: preview, ItemCount: itemCount,
			})
		}
		cursor.Pending = nil
		cursor.AfterLibrary, cursor.AfterName, cursor.AfterExternal = candidate.LibraryID, candidate.NameKey, candidate.ExternalID
		if !candidates.HasMore {
			break
		}
	}
	if !page.HasMore {
		cursor.Pending = nil
	}
	if page.HasMore {
		page.NextCursor, err = encodeCatalogCursor(d.settings.Key, cursor)
		if err != nil {
			return catalogError(w, err)
		}
	}
	for _, collection := range page.Items {
		if err := verifyCatalogCards(r.Context(), d, collection.Preview); err != nil {
			return catalogError(w, err)
		}
	}
	if err := view.revalidateSources(r.Context()); err != nil {
		return catalogError(w, err)
	}
	if err := verifyCatalogSnapshot(r.Context(), d, snapshot); err != nil {
		return catalogError(w, err)
	}
	page.Revision = catalogPublicRevision(d, snapshot, cursorKey, page.Items)
	return renderJSON(w, r, page)
})

var mediaCatalogCollectionWorksHandler = catalogLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	libraryID := r.URL.Query().Get("libraryId")
	collectionID := mux.Vars(r)["collectionId"]
	limit := 20
	if raw := r.URL.Query().Get("limit"); raw != "" {
		value, err := strconv.Atoi(raw)
		if err != nil || value < 1 || value > 100 {
			return catalogError(w, medialibrary.ErrInvalid)
		}
		limit = value
	}
	if len(libraryID) > 128 || len(collectionID) > 128 {
		return catalogError(w, medialibrary.ErrInvalid)
	}
	for key := range r.URL.Query() {
		if key != "libraryId" && key != "limit" && key != "cursor" {
			return catalogError(w, medialibrary.ErrInvalid)
		}
	}
	library, err := d.store.MediaLibrary.GetLibrary(r.Context(), d.user.ID, libraryID)
	if err != nil || !mediaLibraryAccessAllowed(d, library) || library.ArchivedAt != nil {
		return catalogError(w, medialibrary.ErrNotFound)
	}
	snapshot, err := beginCatalogSnapshot(r.Context(), d, libraryID)
	if err != nil {
		return catalogError(w, err)
	}
	query := fmt.Sprintf("collection-works:v2:%q:%q:%d", libraryID, collectionID, limit)
	cursor, err := newCatalogCursor(d, snapshot, query, r.URL.Query().Get("cursor"))
	if err != nil {
		return catalogError(w, err)
	}
	view := newCatalogView(d)
	page := catalogCardPage{Items: make([]catalogCard, 0, limit), PageState: "ready"}
	candidate, err := d.store.MediaLibrary.FindCollectionCandidate(r.Context(), d.user.ID, libraryID, collectionID)
	if err != nil {
		return catalogError(w, err)
	}
	if cursor.Pending != nil && (cursor.Pending.ItemID != candidate.ID || cursor.Pending.FileID != candidate.LibraryID) {
		return catalogError(w, errCatalogCursorStale)
	}
	if cursor.Pending == nil {
		cursor.Pending = &catalogVisibilityCursor{ItemID: candidate.ID, FileID: candidate.LibraryID}
	}
	allowed := cursor.Pending.CollectionAuthorized
	if !allowed {
		var nextInput, nextItem string
		allowed, nextInput, nextItem, _, err = view.collectionAllowed(r.Context(), library, *candidate,
			cursor.Pending.CollectionAfterInput, cursor.Pending.CollectionAfterItem)
		if err != nil {
			if errors.Is(err, errCatalogWorkPending) {
				cursor.Pending.CollectionAfterInput, cursor.Pending.CollectionAfterItem = nextInput, nextItem
				page.PageState, page.HasMore = "deferred", true
			} else {
				return catalogError(w, err)
			}
		} else {
			cursor.Pending.CollectionAuthorized = allowed
			cursor.Pending.CollectionAllowedInput, cursor.Pending.CollectionAllowedItem = nextInput, nextItem
		}
	} else {
		allowed, err = view.collectionSourceAllowed(r.Context(), library, cursor.Pending.CollectionAllowedInput, cursor.Pending.CollectionAllowedItem)
		if err != nil {
			return catalogError(w, err)
		}
		cursor.Pending.CollectionAuthorized = allowed
	}
	if allowed {
		for {
			if view.budget.remaining <= 0 {
				page.PageState, page.HasMore = "partial", true
				break
			}
			candidates, err := d.store.MediaLibrary.ListCollectionWorkCandidates(r.Context(), d.user.ID, *candidate, cursor.AfterID, 1)
			if err != nil {
				return catalogError(w, err)
			}
			if len(candidates.Items) == 0 {
				break
			}
			work := candidates.Items[0]
			if !view.budget.take() {
				page.PageState, page.HasMore = "deferred", true
				break
			}
			card, visible, err := view.projectCollectionWork(r.Context(), library, *candidate, work)
			if err != nil {
				if errors.Is(err, errCatalogWorkPending) {
					page.PageState, page.HasMore = "deferred", true
					break
				}
				return catalogError(w, err)
			}
			if visible {
				if len(page.Items) == limit {
					page.HasMore = true
					break
				}
				page.Items = append(page.Items, card)
			}
			cursor.AfterID = work.ID
			if !candidates.HasMore {
				break
			}
		}
	}
	if !page.HasMore {
		cursor.Pending = nil
	}
	if page.HasMore {
		page.NextCursor, err = encodeCatalogCursor(d.settings.Key, cursor)
		if err != nil {
			return catalogError(w, err)
		}
	}
	if err := verifyCatalogCards(r.Context(), d, page.Items); err != nil {
		return catalogError(w, err)
	}
	if err := view.revalidateSources(r.Context()); err != nil {
		return catalogError(w, err)
	}
	if err := verifyCatalogSnapshot(r.Context(), d, snapshot); err != nil {
		return catalogError(w, err)
	}
	page.Revision = catalogPublicRevision(d, snapshot, query, page.Items)
	return renderJSON(w, r, page)
})
