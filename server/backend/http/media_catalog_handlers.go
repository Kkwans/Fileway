package fbhttp

import (
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"time"
	"unicode"
	"unicode/utf8"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/gorilla/mux"
	"golang.org/x/sync/errgroup"
	"golang.org/x/text/unicode/norm"
)

type catalogSnapshot struct {
	scope     string
	libraryID string
}

func beginCatalogSnapshot(ctx context.Context, d *data, libraryID string) (catalogSnapshot, error) {
	scope, err := catalogScope(ctx, d, libraryID)
	if err != nil {
		return catalogSnapshot{}, err
	}
	return catalogSnapshot{scope: scope, libraryID: libraryID}, nil
}

func verifyCatalogSnapshot(ctx context.Context, d *data, snapshot catalogSnapshot) error {
	now, err := beginCatalogSnapshot(ctx, d, snapshot.libraryID)
	if err != nil {
		return err
	}
	if now != snapshot {
		return errCatalogCursorStale
	}
	return nil
}

func catalogPublicRevision(d *data, snapshot catalogSnapshot, query string, projection any) string {
	mac := hmac.New(sha256.New, d.settings.Key)
	_, _ = fmt.Fprintf(mac, "fileway/catalog-revision/v1\x00%s\x00%s\x00", snapshot.scope, query)
	encoded, _ := json.Marshal(projection)
	_, _ = mac.Write(encoded)
	return base64.RawURLEncoding.EncodeToString(mac.Sum(nil)[:16])
}

func verifyCatalogCards(ctx context.Context, d *data, cards []catalogCard) error {
	for _, card := range cards {
		revision, structureRevision, superseded, err := d.store.MediaLibrary.GetBrowseItemFence(ctx, d.user.ID, card.Ref.LibraryID, card.Ref.ItemID)
		if err != nil {
			return err
		}
		if revision != card.Revision || structureRevision != card.structureRevision || superseded {
			return medialibrary.ErrRevisionConflict
		}
	}
	return nil
}

func newCatalogCursor(d *data, snapshot catalogSnapshot, query, token string) (catalogCursor, error) {
	if token != "" {
		return decodeCatalogCursor(d.settings.Key, token, d.user.ID, d.deviceSession, query, snapshot.scope)
	}
	return catalogCursor{Version: 1, Actor: d.user.ID, Session: d.deviceSession, Query: query, Scope: snapshot.scope, Expires: time.Now().Add(catalogCursorTTL).UnixMilli()}, nil
}

type catalogCardPage struct {
	Items       []catalogCard `json:"items"`
	NextCursor  string        `json:"nextCursor,omitempty"`
	HasMore     bool          `json:"hasMore"`
	PageState   string        `json:"pageState"`
	StateReason string        `json:"stateReason,omitempty"`
	Revision    string        `json:"revision"`
	sawHidden   bool
}

type browseRequest struct {
	LibraryID, Kind, MatchState, Sort, Query, Genre, Country string
	Direction, WatchState, IdentificationSource              string
	Namespace                                                string
	Favorite                                                 bool
	YearFrom, YearTo                                         int
	Limit                                                    int
	Hero                                                     bool
}

func browseQuery(req browseRequest) string {
	base := fmt.Sprintf("browse:%q:%q:%q:%q:%q:%q:%q:%d:%d:%d:%t", req.LibraryID, req.Kind, req.MatchState, req.Sort, req.Query, req.Genre, req.Country, req.YearFrom, req.YearTo, req.Limit, req.Hero)
	if req.Direction != "" || req.WatchState != "" || req.IdentificationSource != "" || req.Favorite {
		base += fmt.Sprintf(":query-v1:%q:%q:%q:%t", req.Direction, req.WatchState, req.IdentificationSource, req.Favorite)
	}
	if req.Namespace != "" {
		base += ":" + req.Namespace
	}
	return base
}

func (v *catalogView) browse(ctx context.Context, snapshot catalogSnapshot, req browseRequest, token string) (catalogCardPage, error) {
	if needsCatalogQuerySnapshot(req) {
		return v.browseSnapshot(ctx, snapshot, req, token, false)
	}
	if req.Sort == "updated" {
		return v.browseUpdated(ctx, snapshot, req, token)
	}
	query := browseQuery(req)
	cursor, err := newCatalogCursor(v.d, snapshot, query, token)
	if err != nil {
		return catalogCardPage{}, err
	}
	page := catalogCardPage{Items: make([]catalogCard, 0, req.Limit), PageState: "ready", Revision: catalogPublicRevision(v.d, snapshot, query, nil)}
	if v.budget.remaining <= 0 && token == "" {
		page.PageState = "preparing"
		return page, nil
	}
candidates:
	for {
		if v.budget.remaining <= 0 {
			page.PageState = "partial"
			page.HasMore = true
			break
		}
		candidateKind := ""
		if req.Kind == "series" {
			candidateKind = "series"
		}
		options := medialibrary.BrowseCandidateOptions{LibraryID: req.LibraryID, OnlyOwned: mediaSharingDisabled(v.d), Sort: req.Sort, Kind: candidateKind, Query: req.Query, AfterID: cursor.AfterID, AfterValue: cursor.AfterValue, Limit: catalogCandidatePageLimit(v.budget.remaining)}
		candidatePage, err := v.d.store.MediaLibrary.ListBrowseCandidates(ctx, v.d.user.ID, options)
		if err != nil {
			return page, err
		}
		if len(candidatePage.Items) == 0 {
			break
		}
		for _, candidate := range candidatePage.Items {
			if v.budget.remaining <= 0 {
				page.PageState = "partial"
				page.HasMore = true
				break candidates
			}
			before := cursor
			if cursor.Pending != nil {
				pending := *cursor.Pending
				before.Pending = &pending
			}
			if cursor.Pending != nil && cursor.Pending.ItemID != candidate.ID {
				return page, errCatalogCursorStale
			}
			if cursor.Pending != nil && (cursor.Pending.ItemRevision != candidate.Revision || cursor.Pending.StructureRevision != candidate.StructureRevision) {
				return page, errCatalogCursorStale
			}
			if cursor.Pending == nil {
				if !v.budget.take() {
					page.PageState = "partial"
					page.HasMore = true
					break candidates
				}
				cursor.Pending = &catalogVisibilityCursor{ItemID: candidate.ID, ItemRevision: candidate.Revision, StructureRevision: candidate.StructureRevision}
			}
			library, err := v.d.store.MediaLibrary.GetLibrary(ctx, v.d.user.ID, candidate.LibraryID)
			if err != nil {
				return page, err
			}
			if !mediaLibraryAccessAllowed(v.d, library) {
				return page, medialibrary.ErrNotFound
			}
			var access catalogAccess
			var visible, complete bool
			if candidate.Kind == "series" {
				if cursor.Pending.Stage == "" {
					cursor.Pending.Stage = "episodes"
					cursor.Pending.Season = -1
					cursor.Pending.Episode = -1
				}
				access, visible, complete, cursor.Pending, err = v.containerAccess(ctx, library, candidate.ID, candidate.ID, "", cursor.Pending)
			} else {
				var next string
				access, visible, complete, next, err = v.leafAccess(ctx, library, candidate.ID, cursor.Pending.SourceAfter)
				if !complete {
					cursor.Pending.SourceAfter = next
				} else {
					cursor.Pending = nil
				}
			}
			if err != nil {
				return page, err
			}
			if !complete {
				page.PageState = "partial"
				page.HasMore = true
				break candidates
			}
			cursor.Pending = nil
			cursor.AfterID = candidate.ID
			if req.Sort == "newest" {
				value := candidate.FirstAddedAt
				cursor.AfterValue = &value
			}
			if req.Sort == "updated" {
				value := int64(0)
				if candidate.SeriesUpdatedAt != nil {
					value = *candidate.SeriesUpdatedAt
				}
				cursor.AfterValue = &value
			}
			if req.Sort == "updated" && candidate.SeriesUpdatedAt == nil {
				visible = false
			}
			if visible {
				card, err := v.projectCard(ctx, library, candidate, access, false)
				if err != nil {
					if errors.Is(err, errCatalogWorkPending) {
						page.PageState = "deferred"
						break candidates
					}
					return page, err
				}
				if card.classificationIncomplete {
					page.PageState = "deferred"
					break candidates
				}
				if req.Sort == "updated" && card.SeriesUpdatedAt == nil {
					visible = false
				}
				if visible && (!req.Hero || (card.MatchState == "local_confirmed" || card.MatchState == "provider_confirmed") && (card.StructureKind == "movie" || card.StructureKind == "series") && card.Title != "") && (req.Kind == "" || req.Kind == card.StructureKind) && (req.MatchState == "" || req.MatchState == card.MatchState) && catalogSearchMatches(req.Query, card.Title, card.OriginalTitle) && catalogFacetMatches(req, card) {
					if len(page.Items) == req.Limit {
						cursor = before
						page.HasMore = true
						break candidates
					}
					page.Items = append(page.Items, card)
				}
			} else {
				page.sawHidden = true
			}
		}
		if !candidatePage.HasMore {
			break
		}
	}
	if page.HasMore {
		page.NextCursor, err = encodeCatalogCursor(v.d.settings.Key, cursor)
		if err != nil {
			return page, err
		}
	}
	if err = verifyCatalogCards(ctx, v.d, page.Items); err != nil {
		return page, err
	}
	page.Revision = catalogPublicRevision(v.d, snapshot, query, struct {
		Items []catalogCard
		State string
	}{page.Items, page.PageState})
	return page, nil
}

// Update order is computed only after each episode's source has been checked.
// If the bounded traversal cannot finish, do not sort by the hidden global
// series timestamp or publish a misleading top-N.
func (v *catalogView) browseUpdated(ctx context.Context, snapshot catalogSnapshot, req browseRequest, token string) (catalogCardPage, error) {
	query := browseQuery(req)
	cursor, err := newCatalogCursor(v.d, snapshot, query, token)
	if err != nil {
		return catalogCardPage{}, err
	}
	page := catalogCardPage{Items: []catalogCard{}, PageState: "ready", Revision: catalogPublicRevision(v.d, snapshot, query, nil)}
	if v.budget.remaining <= 0 && token == "" {
		page.PageState = "deferred"
		return page, nil
	}
	var cards []catalogCard
	after := ""
	for {
		candidates, err := v.d.store.MediaLibrary.ListBrowseCandidates(ctx, v.d.user.ID, medialibrary.BrowseCandidateOptions{LibraryID: req.LibraryID, OnlyOwned: mediaSharingDisabled(v.d), Sort: "id", Kind: "series", AfterID: after, Limit: 100})
		if err != nil {
			return page, err
		}
		for _, candidate := range candidates.Items {
			if !v.budget.take() {
				page.PageState = "deferred"
				return page, nil
			}
			library, err := v.d.store.MediaLibrary.GetLibrary(ctx, v.d.user.ID, candidate.LibraryID)
			if err != nil {
				return page, err
			}
			if !mediaLibraryAccessAllowed(v.d, library) {
				return page, medialibrary.ErrNotFound
			}
			access, visible, complete, _, err := v.containerAccess(ctx, library, candidate.ID, candidate.ID, "", nil)
			if err != nil {
				return page, err
			}
			if !complete {
				page.PageState = "deferred"
				return page, nil
			}
			if !visible {
				after = candidate.ID
				continue
			}
			card, err := v.projectCard(ctx, library, candidate, access, true)
			if err != nil {
				if errors.Is(err, errCatalogWorkPending) {
					page.PageState = "deferred"
					return page, nil
				}
				return page, err
			}
			if card.classificationIncomplete {
				page.PageState = "deferred"
				return page, nil
			}
			if card.Episodes != nil && card.Episodes.CountState == "error" {
				return page, medialibrary.ErrRevisionConflict
			}
			if card.Episodes != nil && card.Episodes.CountState == "deferred" {
				page.PageState = "deferred"
				return page, nil
			}
			if card.SeriesUpdatedAt != nil && (req.MatchState == "" || req.MatchState == card.MatchState) && catalogSearchMatches(req.Query, card.Title, card.OriginalTitle) && catalogFacetMatches(req, card) {
				cards = append(cards, card)
			}
			after = candidate.ID
		}
		if !candidates.HasMore {
			break
		}
		if len(candidates.Items) == 0 {
			return page, medialibrary.ErrInvalid
		}
	}
	sort.Slice(cards, func(i, j int) bool {
		if *cards[i].SeriesUpdatedAt != *cards[j].SeriesUpdatedAt {
			return *cards[i].SeriesUpdatedAt > *cards[j].SeriesUpdatedAt
		}
		return cards[i].Ref.ItemID < cards[j].Ref.ItemID
	})
	prefix := func(boundary int64, id string) string {
		type key struct {
			ID    string
			Added int64
		}
		visible := make([]key, 0, len(cards))
		for _, card := range cards {
			value := *card.SeriesUpdatedAt
			if value > boundary || value == boundary && card.Ref.ItemID <= id {
				visible = append(visible, key{card.Ref.ItemID, value})
			}
		}
		return catalogPublicRevision(v.d, snapshot, query, visible)
	}
	if cursor.AfterValue != nil && cursor.OrderPrefix != prefix(*cursor.AfterValue, cursor.AfterID) {
		return page, errCatalogCursorStale
	}
	for _, card := range cards {
		if cursor.AfterValue != nil && (*card.SeriesUpdatedAt > *cursor.AfterValue || *card.SeriesUpdatedAt == *cursor.AfterValue && card.Ref.ItemID <= cursor.AfterID) {
			continue
		}
		if len(page.Items) == req.Limit {
			page.HasMore = true
			break
		}
		page.Items = append(page.Items, card)
	}
	if page.HasMore {
		last := page.Items[len(page.Items)-1]
		value := *last.SeriesUpdatedAt
		cursor.AfterValue, cursor.AfterID = &value, last.Ref.ItemID
		cursor.OrderPrefix = prefix(value, last.Ref.ItemID)
		page.NextCursor, err = encodeCatalogCursor(v.d.settings.Key, cursor)
	}
	if err == nil {
		err = verifyCatalogCards(ctx, v.d, cards)
	}
	page.Revision = catalogPublicRevision(v.d, snapshot, query, struct {
		Items []catalogCard
		State string
	}{page.Items, page.PageState})
	return page, err
}

func catalogFacetMatches(req browseRequest, card catalogCard) bool {
	if req.Genre != "" && !catalogFacetContains(card.ContentCategories, req.Genre) {
		return false
	}
	if req.Country != "" && !catalogFacetContains(card.Countries, req.Country) {
		return false
	}
	if req.YearFrom > 0 && (card.Year == nil || *card.Year < req.YearFrom) {
		return false
	}
	if req.YearTo > 0 && (card.Year == nil || *card.Year > req.YearTo) {
		return false
	}
	return true
}

func catalogFacetContains(values []string, expected string) bool {
	needle := norm.NFKC.String(strings.ToLower(strings.TrimSpace(expected)))
	for _, value := range values {
		if norm.NFKC.String(strings.ToLower(strings.TrimSpace(value))) == needle {
			return true
		}
	}
	return false
}

func catalogSearchMatches(query, title string, original *string) bool {
	needle := norm.NFKC.String(strings.ToLower(strings.TrimSpace(query)))
	if needle == "" {
		return true
	}
	values := []string{title}
	if original != nil {
		values = append(values, *original)
	}
	for _, value := range values {
		if strings.Contains(norm.NFKC.String(strings.ToLower(value)), needle) {
			return true
		}
	}
	return false
}

func parseBrowseYear(raw string) (int, error) {
	if raw == "" {
		return 0, nil
	}
	value, err := strconv.Atoi(raw)
	if err != nil || value < 1800 || value > 2199 {
		return 0, medialibrary.ErrInvalid
	}
	return value, nil
}

func parseBrowseRequest(r *http.Request) (browseRequest, error) {
	req := browseRequest{LibraryID: r.URL.Query().Get("libraryId"), Kind: r.URL.Query().Get("structureKind"), MatchState: r.URL.Query().Get("matchState"), Sort: r.URL.Query().Get("sort"), Query: strings.TrimSpace(r.URL.Query().Get("q")), Genre: strings.TrimSpace(r.URL.Query().Get("genre")), Country: strings.TrimSpace(r.URL.Query().Get("country")), Direction: r.URL.Query().Get("direction"), WatchState: r.URL.Query().Get("watchState"), IdentificationSource: r.URL.Query().Get("identificationSource"), Limit: 20}
	var err error
	if req.YearFrom, err = parseBrowseYear(r.URL.Query().Get("yearFrom")); err != nil {
		return req, err
	}
	if req.YearTo, err = parseBrowseYear(r.URL.Query().Get("yearTo")); err != nil {
		return req, err
	}
	if req.Sort == "" {
		req.Sort = "id"
	}
	if req.Sort == "title" || req.Sort == "released" || req.Sort == "rating" {
		if req.Direction == "" {
			req.Direction = "desc"
			if req.Sort == "title" {
				req.Direction = "asc"
			}
		}
	} else if req.Direction != "" {
		return req, medialibrary.ErrInvalid
	}
	if raw, present := r.URL.Query()["favorite"]; present {
		if len(raw) != 1 || raw[0] != "true" {
			return req, medialibrary.ErrInvalid
		}
		req.Favorite = true
	}
	if raw := r.URL.Query().Get("limit"); raw != "" {
		value, err := strconv.Atoi(raw)
		if err != nil || value < 1 || value > 100 {
			return req, medialibrary.ErrInvalid
		}
		req.Limit = value
	}
	if len(req.LibraryID) > 128 || req.Sort != "id" && req.Sort != "newest" && req.Sort != "updated" && req.Sort != "title" && req.Sort != "released" && req.Sort != "rating" || req.Direction != "" && req.Direction != "asc" && req.Direction != "desc" ||
		req.WatchState != "" && req.WatchState != "unwatched" && req.WatchState != "in_progress" && req.WatchState != "watched" ||
		req.IdentificationSource != "" && req.IdentificationSource != "nfo" && req.IdentificationSource != "tmdb" && req.IdentificationSource != "unmatched" ||
		req.Kind != "" && req.Kind != "movie" && req.Kind != "series" && req.Kind != "video" || req.MatchState != "" && req.MatchState != "unmatched" && req.MatchState != "local_confirmed" && req.MatchState != "provider_confirmed" && req.MatchState != "needs_review" ||
		utf8.RuneCountInString(req.Query) > 200 || len(req.Query) > 800 || strings.IndexFunc(req.Query, unicode.IsControl) >= 0 ||
		utf8.RuneCountInString(req.Genre) > 100 || len(req.Genre) > 400 || strings.IndexFunc(req.Genre, unicode.IsControl) >= 0 ||
		utf8.RuneCountInString(req.Country) > 100 || len(req.Country) > 400 || strings.IndexFunc(req.Country, unicode.IsControl) >= 0 ||
		req.YearFrom > 0 && req.YearTo > 0 && req.YearFrom > req.YearTo {
		return req, medialibrary.ErrInvalid
	}
	for key, values := range r.URL.Query() {
		if len(values) != 1 || key != "libraryId" && key != "structureKind" && key != "matchState" && key != "sort" && key != "direction" && key != "limit" && key != "cursor" && key != "q" && key != "genre" && key != "country" && key != "yearFrom" && key != "yearTo" && key != "watchState" && key != "identificationSource" && key != "favorite" {
			return req, medialibrary.ErrInvalid
		}
	}
	if req.Sort == "updated" {
		if req.Kind != "" && req.Kind != "series" {
			return req, medialibrary.ErrInvalid
		}
		req.Kind = "series"
	}
	return req, nil
}

var mediaCatalogItemsHandler = catalogLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	req, err := parseBrowseRequest(r)
	if err != nil {
		return catalogError(w, err)
	}
	if req.LibraryID != "" {
		library, err := d.store.MediaLibrary.GetLibrary(r.Context(), d.user.ID, req.LibraryID)
		if err != nil || !mediaLibraryAccessAllowed(d, library) || library.ArchivedAt != nil {
			return catalogError(w, medialibrary.ErrNotFound)
		}
	}
	snapshot, err := beginCatalogSnapshot(r.Context(), d, req.LibraryID)
	if err != nil {
		return catalogError(w, err)
	}
	view := newCatalogView(d)
	page, err := view.browse(r.Context(), snapshot, req, r.URL.Query().Get("cursor"))
	if err == nil {
		err = view.revalidateSources(r.Context())
	}
	if err == nil {
		err = verifyCatalogSnapshot(r.Context(), d, snapshot)
	}
	if err == nil {
		err = view.verifyQueryRevision(r.Context())
	}
	if err != nil {
		return catalogError(w, err)
	}
	return renderJSON(w, r, page)
})

type catalogHomeRow struct {
	ID          string                `json:"id"`
	Kind        string                `json:"kind"`
	State       string                `json:"state"`
	Endpoint    string                `json:"endpoint"`
	Items       []catalogCard         `json:"items,omitempty"`
	Continuing  []catalogContinueItem `json:"continuing,omitempty"`
	NextCursor  string                `json:"nextCursor,omitempty"`
	HasMore     bool                  `json:"hasMore"`
	Revision    string                `json:"revision"`
	StateReason string                `json:"stateReason,omitempty"`
}
type catalogHome struct {
	SchemaVersion            int                      `json:"schemaVersion"`
	State                    string                   `json:"state"`
	Libraries                []mediaLibrarySummary    `json:"libraries"`
	Hero                     *catalogHomeRow          `json:"hero,omitempty"`
	Rows                     []catalogHomeRow         `json:"rows"`
	Capabilities             map[string]bool          `json:"capabilities"`
	CatalogQueryCapabilities catalogQueryCapabilities `json:"catalogQueryCapabilities"`
	CanActions               map[string]bool          `json:"canActions"`
	ActionReasons            map[string]string        `json:"actionReasons"`
}

type catalogQueryCapabilities struct {
	Sorts              []string `json:"sorts"`
	Directions         []string `json:"directions"`
	Filters            []string `json:"filters"`
	Facets             bool     `json:"facets"`
	Favorites          bool     `json:"favorites"`
	SnapshotItemLimit  int      `json:"snapshotItemLimit"`
	SnapshotProofLimit int      `json:"snapshotProofLimit"`
}

func localCatalogQueryCapabilities() catalogQueryCapabilities {
	return catalogQueryCapabilities{Sorts: []string{"id", "newest", "updated", "title", "released", "rating"},
		Directions: []string{"asc", "desc"}, Filters: []string{"searchSort", "watchState", "identificationSource", "favorite", "genre", "country", "year", "structureKind"}, Facets: true, Favorites: true,
		SnapshotItemLimit: maxCatalogSnapshotCards, SnapshotProofLimit: maxCatalogSnapshotProofs}
}

func homeRow(id string, page catalogCardPage) catalogHomeRow {
	return catalogHomeRow{ID: id, Kind: strings.ReplaceAll(id, "-", "_"), State: page.PageState, StateReason: page.StateReason, Endpoint: "/api/media-library/v1/home/rows/" + id, Items: page.Items, NextCursor: page.NextCursor, HasMore: page.HasMore, Revision: page.Revision}
}

var mediaCatalogHomeHandler = catalogLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	snapshot, err := beginCatalogSnapshot(r.Context(), d, "")
	if err != nil {
		return catalogError(w, err)
	}
	result := catalogHome{SchemaVersion: 1, State: "no_libraries", Libraries: []mediaLibrarySummary{}, Rows: []catalogHomeRow{}, Capabilities: map[string]bool{"watchState": true, "favorites": true, "manualUserState": true, "search": true, "fileSearch": true, "collections": true, "sourceStates": true, "categories": false, "localCatalog": true}, CatalogQueryCapabilities: localCatalogQueryCapabilities(), CanActions: map[string]bool{"createLibrary": d.deviceSession == ""}, ActionReasons: map[string]string{}}
	if d.deviceSession != "" {
		result.ActionReasons["createLibrary"] = "not_granted"
	}
	after := ""
	for {
		page, err := d.store.MediaLibrary.ListLibraries(r.Context(), d.user.ID, medialibrary.LibraryListOptions{OnlyOwned: mediaSharingDisabled(d), AfterID: after, Limit: 100})
		if err != nil {
			return catalogError(w, err)
		}
		for _, lib := range page.Items {
			result.Libraries = append(result.Libraries, librarySummary(&lib))
		}
		if page.NextCursor == "" {
			break
		}
		after = page.NextCursor
	}
	if len(result.Libraries) > 0 {
		view := newCatalogView(d)
		continueView := newCatalogView(d)
		continuing, err := continueView.continueRow(r.Context(), snapshot, "")
		if err == nil {
			err = continueView.revalidateSources(r.Context())
		}
		if err != nil {
			if r.Context().Err() != nil {
				return catalogError(w, r.Context().Err())
			}
			continuing = catalogHomeRow{ID: "continue", Kind: "continue", State: "deferred", Endpoint: continueEndpoint,
				Revision: catalogPublicRevision(d, snapshot, "continue", nil)}
		}
		result.Rows = append(result.Rows, continuing)
		addedView, heroView, updatedView, favoritesView := newCatalogView(d), newCatalogView(d), newCatalogView(d), newCatalogView(d)
		var added, hero, updated, favorites catalogCardPage
		group, groupCtx := errgroup.WithContext(r.Context())
		group.Go(func() error {
			var err error
			added, err = addedView.browse(groupCtx, snapshot, browseRequest{Sort: "newest", Limit: 12}, "")
			return err
		})
		group.Go(func() error {
			var err error
			favorites, err = favoritesView.browse(groupCtx, snapshot, browseRequest{Sort: "newest", Limit: 12, Favorite: true, Namespace: "home:favorites"}, "")
			if errors.Is(err, errCatalogCursorStale) || errors.Is(err, errCatalogWorkPending) {
				favorites = catalogCardPage{Items: []catalogCard{}, PageState: "deferred", StateReason: "catalog_changed", Revision: catalogPublicRevision(d, snapshot, "home:favorites", nil)}
				favoritesView = newCatalogView(d)
				return nil
			}
			return err
		})
		group.Go(func() error {
			var err error
			hero, err = heroView.browse(groupCtx, snapshot, browseRequest{Sort: "newest", Limit: 5, Hero: true}, "")
			return err
		})
		group.Go(func() error {
			var err error
			updated, err = updatedView.browse(groupCtx, snapshot, browseRequest{Sort: "updated", Kind: "series", Limit: 12}, "")
			return err
		})
		if err := group.Wait(); err != nil {
			return catalogError(w, err)
		}
		if err := favoritesView.verifyQueryRevision(r.Context()); err != nil {
			if !errors.Is(err, errCatalogCursorStale) {
				return catalogError(w, err)
			}
			favorites = catalogCardPage{Items: []catalogCard{}, PageState: "deferred", StateReason: "catalog_changed", Revision: catalogPublicRevision(d, snapshot, "home:favorites", nil)}
			favoritesView = newCatalogView(d)
		}
		mergeChecks := func(source *catalogView) {
			for key, check := range source.checks {
				if current, ok := view.checks[key]; ok {
					for itemID := range check.ItemIDs {
						current.ItemIDs[itemID] = true
					}
				} else {
					view.checks[key] = check
				}
			}
			for key, check := range source.metadataChecks {
				view.metadataChecks[key] = check
			}
		}
		mergeChecks(addedView)
		mergeChecks(heroView)
		mergeChecks(updatedView)
		mergeChecks(favoritesView)
		if len(added.Items) > 0 || added.PageState != "ready" {
			result.Rows = append(result.Rows, homeRow("recently-added", added))
		}
		if len(hero.Items) > 0 || hero.PageState != "ready" {
			row := homeRow("hero", hero)
			result.Hero = &row
		}
		if len(updated.Items) > 0 || updated.PageState != "ready" {
			result.Rows = append(result.Rows, homeRow("recently-updated-series", updated))
		}
		if len(favorites.Items) > 0 || favorites.PageState != "ready" {
			result.Rows = append(result.Rows, homeRow("favorites", favorites))
		}
		result.State = "ready"
		if added.PageState == "partial" {
			result.State = "partial"
		} else if len(added.Items) == 0 {
			if added.sawHidden {
				result.State = "restricted"
			} else {
				result.State = "empty_library"
			}
		} else {
			offline, anyOffline := true, false
			for _, card := range added.Items {
				if card.Availability == "offline" {
					anyOffline = true
				}
				if card.Availability != "offline" && card.Availability != "missing" {
					offline = false
					break
				}
			}
			if offline && anyOffline {
				if added.HasMore {
					result.State = "partial"
				} else {
					result.State = "source_offline"
				}
			}
		}
		active, err := d.store.MediaLibrary.HasVisibleCatalogScan(r.Context(), d.user.ID, mediaSharingDisabled(d))
		if err != nil {
			return catalogError(w, err)
		}
		if active && result.State != "restricted" && result.State != "partial" {
			result.State = "scanning"
		}
		if hero.PageState != "ready" || updated.PageState != "ready" || favorites.PageState != "ready" {
			result.State = "partial"
		}
		if err = view.revalidateSources(r.Context()); err != nil {
			return catalogError(w, err)
		}
		if err = favoritesView.verifyQueryRevision(r.Context()); err != nil {
			if !errors.Is(err, errCatalogCursorStale) {
				return catalogError(w, err)
			}
			// A busy scan may invalidate only the strict favorites ranking after
			// the ordinary home rows were read. Never discard those usable rows.
			for index := range result.Rows {
				if result.Rows[index].ID == "favorites" {
					result.Rows[index] = homeRow("favorites", catalogCardPage{Items: []catalogCard{}, PageState: "deferred", StateReason: "catalog_changed", Revision: catalogPublicRevision(d, snapshot, "home:favorites", nil)})
				}
			}
			result.State = "partial"
		}
	}
	if err = verifyCatalogSnapshot(r.Context(), d, snapshot); err != nil {
		return catalogError(w, err)
	}
	return renderJSON(w, r, result)
})

var mediaCatalogHomeRowHandler = catalogLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	id := mux.Vars(r)["rowId"]
	req := browseRequest{Limit: 12, Sort: "newest"}
	switch id {
	case "continue":
	case "hero":
		req.Hero = true
		req.Limit = 5
	case "recently-added":
	case "favorites":
		req.Favorite = true
		req.Namespace = "home:favorites"
	case "recently-updated-series":
		req.Sort = "updated"
		req.Kind = "series"
	case "unmatched":
		req.Kind = "video"
		req.MatchState = "unmatched"
	default:
		return catalogError(w, medialibrary.ErrNotFound)
	}
	snapshot, err := beginCatalogSnapshot(r.Context(), d, "")
	if err != nil {
		return catalogError(w, err)
	}
	view := newCatalogView(d)
	if id == "continue" {
		row, err := view.continueRow(r.Context(), snapshot, r.URL.Query().Get("cursor"))
		if err == nil {
			err = view.revalidateSources(r.Context())
		}
		if err == nil {
			err = verifyCatalogSnapshot(r.Context(), d, snapshot)
		}
		if err != nil {
			return catalogError(w, err)
		}
		return renderJSON(w, r, row)
	}
	page, err := view.browse(r.Context(), snapshot, req, r.URL.Query().Get("cursor"))
	if err == nil {
		err = view.revalidateSources(r.Context())
	}
	if err == nil {
		err = verifyCatalogSnapshot(r.Context(), d, snapshot)
	}
	if err == nil {
		err = view.verifyQueryRevision(r.Context())
	}
	if err != nil {
		return catalogError(w, err)
	}
	return renderJSON(w, r, homeRow(id, page))
})
