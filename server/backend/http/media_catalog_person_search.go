package fbhttp

import (
	"context"
	"errors"
	"fmt"
	"net/http"
	"slices"
	"strconv"
	"strings"
	"unicode"
	"unicode/utf8"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/gorilla/mux"
)

type catalogPersonRef struct {
	LibraryID string `json:"libraryId"`
	PersonID  string `json:"personId"`
}

type catalogPerson struct {
	Ref          catalogPersonRef `json:"ref"`
	Name         string           `json:"name"`
	Roles        []string         `json:"roles"`
	PreviewTitle string           `json:"previewTitle,omitempty"`
	Portrait     *catalogArtwork  `json:"portrait,omitempty"`
	Preview      []catalogCard    `json:"preview"`
}

type catalogPersonPage struct {
	Items      []catalogPerson `json:"items"`
	NextCursor string          `json:"nextCursor,omitempty"`
	HasMore    bool            `json:"hasMore"`
	PageState  string          `json:"pageState"`
	Revision   string          `json:"revision"`
}

func (v *catalogView) projectPersonWork(ctx context.Context, library *medialibrary.Library, candidate medialibrary.BrowseCandidate) (catalogCard, bool, error) {
	item := medialibrary.CatalogItem{ID: candidate.ID, Kind: candidate.Kind}
	access, visible, complete, _, err := v.itemAccess(ctx, library, &item, nil)
	if err != nil {
		return catalogCard{}, false, err
	}
	if !complete {
		return catalogCard{}, false, errCatalogWorkPending
	}
	if !visible {
		return catalogCard{}, false, nil
	}
	card, err := v.projectCard(ctx, library, candidate, access, false)
	if err != nil {
		return catalogCard{}, false, err
	}
	if card.classificationIncomplete {
		return catalogCard{}, false, errCatalogWorkPending
	}
	return card, true, nil
}

// Anchor the name and representative title to an authorized matching work.
// Other authorized works can contribute occupations, never a different name.
func personFromVisibleMatch(ref catalogPersonRef, query string, match *medialibrary.ProviderMatch) (catalogPerson, int) {
	person := catalogPerson{Ref: ref, Preview: []catalogCard{}}
	position := -1
	needle := strings.ToLower(query)
	for index, credit := range match.Document.Item.Credits {
		names := credit.Fields["name"]
		if len(names) != 1 || strings.TrimSpace(names[0]) == "" {
			continue
		}
		var role string
		switch credit.Kind {
		case "actor":
			role = "演员"
		case "director":
			role = "导演"
		case "writer":
			role = "编剧"
		default:
			continue
		}
		for _, id := range credit.ExternalIDs {
			if id.Provider != "tmdb" {
				continue
			}
			if "tmdb_person_"+id.Value == ref.PersonID {
				if !slices.Contains(person.Roles, role) {
					person.Roles = append(person.Roles, role)
				}
				if position == -1 && strings.Contains(strings.ToLower(names[0]), needle) {
					person.Name, position = names[0], index
				}
			}
			break
		}
	}
	slices.Sort(person.Roles)
	if titles := match.Document.Item.Fields["title"]; len(titles) > 0 {
		person.PreviewTitle = titles[0]
	}
	return person, position
}

// Lightweight results never project cards. A single-occupation match needs
// no other work reads after the first authorized credit.
func (v *catalogView) completePerson(ctx context.Context, library *medialibrary.Library, person *catalogPerson, candidate medialibrary.PersonCandidate,
	access catalogAccess, preview bool, proofs map[catalogRef]medialibrary.BrowseCandidate) error {
	first := candidate.Work
	if preview {
		card, err := v.projectCard(ctx, library, first, access, false)
		if err != nil {
			return err
		}
		if card.classificationIncomplete {
			return errCatalogWorkPending
		}
		person.Preview = append(person.Preview, card)
	} else {
		proofs[catalogRef{library.ID, first.ID}] = first
	}
	after := ""
	for (preview && len(person.Preview) < 3) || len(person.Roles) < candidate.RoleCount {
		var exclude []string
		if !preview || len(person.Preview) == 3 {
			exclude = person.Roles
		}
		works, err := v.d.store.MediaLibrary.ListPersonWorkCandidatesExceptRoles(ctx, v.d.user.ID, library.ID, person.Ref.PersonID, after, 8, exclude)
		if err != nil {
			return err
		}
		for _, work := range works.Items {
			after = work.ID
			if work.ID == first.ID {
				continue
			}
			wantCard := preview && len(person.Preview) < 3
			wantRoles := len(person.Roles) < candidate.RoleCount
			if !wantCard && !wantRoles {
				return nil
			}
			if !v.budget.take() {
				return errCatalogWorkPending
			}
			item := medialibrary.CatalogItem{ID: work.ID, Kind: work.Kind}
			access, visible, complete, _, err := v.itemAccess(ctx, library, &item, nil)
			if err != nil {
				return err
			}
			if !complete {
				return errCatalogWorkPending
			}
			if !visible {
				continue
			}
			if wantRoles {
				match, err := v.d.store.MediaLibrary.VisibleProviderMatch(ctx, v.d.user.ID, library.ID, work.ID, work.Revision)
				if err != nil {
					return err
				}
				if match == nil {
					return medialibrary.ErrRevisionConflict
				}
				other, _ := personFromVisibleMatch(person.Ref, "", match)
				for _, role := range other.Roles {
					if !slices.Contains(person.Roles, role) {
						person.Roles = append(person.Roles, role)
					}
				}
				slices.Sort(person.Roles)
				if !wantCard {
					proofs[catalogRef{library.ID, work.ID}] = work
				}
			}
			if wantCard {
				card, err := v.projectCard(ctx, library, work, access, false)
				if err != nil {
					return err
				}
				if card.classificationIncomplete {
					return errCatalogWorkPending
				}
				person.Preview = append(person.Preview, card)
			}
		}
		if !works.HasMore {
			break
		}
	}
	return nil
}

func parsePersonSearchRequest(r *http.Request) (string, string, int, error) {
	query := strings.TrimSpace(r.URL.Query().Get("q"))
	libraryID := r.URL.Query().Get("libraryId")
	limit := 20
	if raw := r.URL.Query().Get("limit"); raw != "" {
		value, err := strconv.Atoi(raw)
		if err != nil || value < 1 || value > 50 {
			return "", "", 0, medialibrary.ErrInvalid
		}
		limit = value
	}
	if query == "" || len(libraryID) > 128 || utf8.RuneCountInString(query) > 200 || len(query) > 800 || strings.IndexFunc(query, unicode.IsControl) >= 0 {
		return "", "", 0, medialibrary.ErrInvalid
	}
	if preview := r.URL.Query().Get("preview"); preview != "" && preview != "0" && preview != "1" {
		return "", "", 0, medialibrary.ErrInvalid
	}
	for key := range r.URL.Query() {
		if key != "q" && key != "libraryId" && key != "limit" && key != "cursor" && key != "preview" {
			return "", "", 0, medialibrary.ErrInvalid
		}
	}
	return query, libraryID, limit, nil
}

var mediaCatalogPeopleHandler = catalogLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	query, libraryID, limit, err := parsePersonSearchRequest(r)
	if err != nil {
		return catalogError(w, err)
	}
	snapshot, err := beginCatalogSnapshot(r.Context(), d, libraryID)
	if err != nil {
		return catalogError(w, err)
	}
	view := newCatalogView(d)
	page, err := view.searchPeople(r.Context(), snapshot, query, limit, r.URL.Query().Get("preview") != "0", r.URL.Query().Get("cursor"))
	if err != nil {
		return catalogError(w, err)
	}
	return renderJSON(w, r, page)
})

func (v *catalogView) searchPeople(ctx context.Context, snapshot catalogSnapshot, query string, limit int, preview bool, token string) (catalogPersonPage, error) {
	d := v.d
	cursorKey := fmt.Sprintf("people:%q:%q:%d", snapshot.libraryID, query, limit)
	cursor, err := newCatalogCursor(d, snapshot, cursorKey, token)
	if err != nil {
		return catalogPersonPage{}, err
	}
	page := catalogPersonPage{Items: make([]catalogPerson, 0, limit), PageState: "ready"}
	proofs := make(map[catalogRef]medialibrary.BrowseCandidate)
	libraries := make(map[string]*medialibrary.Library)
candidates:
	for {
		options := medialibrary.PersonCandidateOptions{
			LibraryID: snapshot.libraryID, OnlyOwned: mediaSharingDisabled(d), Query: query,
			AfterID: cursor.AfterID, AfterLibrary: cursor.AfterLibrary, Limit: catalogCandidatePageLimit(v.budget.remaining),
		}
		// Parent tracks a rejected work within the current person and library.
		// Pending resumes a partially checked source in the next matching work.
		if cursor.Parent != nil {
			options.AfterItem = cursor.Parent.ItemID
		}
		batch, err := d.store.MediaLibrary.ListPersonCandidates(ctx, d.user.ID, options)
		if err != nil {
			return page, err
		}
		for _, candidate := range batch.Items {
			work := candidate.Work
			ref := catalogPersonRef{LibraryID: work.LibraryID, PersonID: candidate.ID}
			if n := len(page.Items); n > 0 && page.Items[n-1].Ref == ref {
				continue
			}
			if v.budget.remaining <= catalogContinuationReserve+1 {
				page.PageState, page.HasMore = "partial", true
				break candidates
			}
			v.budget.take()
			library := libraries[work.LibraryID]
			if library == nil {
				library, err = d.store.MediaLibrary.GetLibrary(ctx, d.user.ID, work.LibraryID)
				if err != nil {
					return page, err
				}
				if !mediaLibraryAccessAllowed(d, library) || library.ArchivedAt != nil {
					return page, medialibrary.ErrNotFound
				}
				libraries[work.LibraryID] = library
			}
			if p := cursor.Pending; p != nil && (p.ItemID != work.ID || p.ItemRevision != work.Revision || p.StructureRevision != work.StructureRevision) {
				return page, errCatalogCursorStale
			}
			item := medialibrary.CatalogItem{ID: work.ID, Kind: work.Kind}
			access, visible, complete, pending, err := v.itemAccess(ctx, library, &item, cursor.Pending)
			if err != nil {
				return page, err
			}
			if !complete {
				pending.ItemRevision, pending.StructureRevision = work.Revision, work.StructureRevision
				cursor.Pending = pending
				page.PageState, page.HasMore = "partial", true
				break candidates
			}
			cursor.Pending = nil
			if !visible {
				cursor.AfterID, cursor.AfterLibrary = candidate.ID, work.LibraryID
				cursor.Parent = &catalogVisibilityCursor{ItemID: work.ID}
				continue
			}
			match, err := d.store.MediaLibrary.VisibleProviderMatch(ctx, d.user.ID, work.LibraryID, work.ID, work.Revision)
			if err != nil {
				return page, err
			}
			if match == nil {
				return page, medialibrary.ErrRevisionConflict
			}
			person, position := personFromVisibleMatch(ref, query, match)
			if position < 0 {
				cursor.AfterID, cursor.AfterLibrary = candidate.ID, work.LibraryID
				cursor.Parent = &catalogVisibilityCursor{ItemID: work.ID}
				continue
			}
			if len(page.Items) == limit {
				page.HasMore = true
				break candidates
			}
			if err := v.completePerson(ctx, library, &person, candidate, access, preview, proofs); err != nil {
				if errors.Is(err, errCatalogWorkPending) && len(page.Items) > 0 {
					page.PageState, page.HasMore = "deferred", true
					break candidates
				}
				return page, err
			}
			if preview {
				person.Portrait = tmdbCreditPortrait(work.LibraryID, work.ID, work.Revision, match, position)
			}
			page.Items = append(page.Items, person)
			cursor.AfterID, cursor.AfterLibrary, cursor.Parent = candidate.ID, work.LibraryID, nil
		}
		if !batch.HasMore {
			break
		}
	}
	if page.HasMore {
		page.NextCursor, err = encodeCatalogCursor(d.settings.Key, cursor)
		if err != nil {
			return page, err
		}
	}
	for _, work := range proofs {
		revision, structure, superseded, err := d.store.MediaLibrary.GetBrowseItemFence(ctx, d.user.ID, work.LibraryID, work.ID)
		if err != nil {
			return page, err
		}
		if superseded || revision != work.Revision || structure != work.StructureRevision {
			return page, medialibrary.ErrRevisionConflict
		}
	}
	for _, person := range page.Items {
		if err := verifyCatalogCards(ctx, d, person.Preview); err != nil {
			return page, err
		}
	}
	if err := v.revalidateSources(ctx); err != nil {
		return page, err
	}
	if err := verifyCatalogSnapshot(ctx, d, snapshot); err != nil {
		return page, err
	}
	page.Revision = catalogPublicRevision(d, snapshot, cursorKey, page.Items)
	return page, nil
}

var mediaCatalogPersonWorksHandler = catalogLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	libraryID := r.URL.Query().Get("libraryId")
	personID := mux.Vars(r)["personId"]
	limit := 20
	if raw := r.URL.Query().Get("limit"); raw != "" {
		value, err := strconv.Atoi(raw)
		if err != nil || value < 1 || value > 100 {
			return catalogError(w, medialibrary.ErrInvalid)
		}
		limit = value
	}
	if len(libraryID) > 128 {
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
	query := fmt.Sprintf("person-works:%q:%q:%d", libraryID, personID, limit)
	cursor, err := newCatalogCursor(d, snapshot, query, r.URL.Query().Get("cursor"))
	if err != nil {
		return catalogError(w, err)
	}
	view := newCatalogView(d)
	page := catalogCardPage{Items: make([]catalogCard, 0, limit), PageState: "ready"}
	for {
		if view.budget.remaining <= 0 {
			page.PageState, page.HasMore = "partial", true
			break
		}
		candidates, err := d.store.MediaLibrary.ListPersonWorkCandidates(r.Context(), d.user.ID, libraryID, personID, cursor.AfterID, 1)
		if err != nil {
			return catalogError(w, err)
		}
		if len(candidates.Items) == 0 {
			break
		}
		candidate := candidates.Items[0]
		before := cursor
		if !view.budget.take() {
			cursor = before
			page.PageState, page.HasMore = "deferred", true
			break
		}
		card, visible, err := view.projectPersonWork(r.Context(), library, candidate)
		if err != nil {
			if errors.Is(err, errCatalogWorkPending) {
				cursor = before
				page.PageState, page.HasMore = "deferred", true
				break
			}
			return catalogError(w, err)
		}
		if visible {
			if len(page.Items) == limit {
				cursor = before
				page.HasMore = true
				break
			}
			page.Items = append(page.Items, card)
		}
		cursor.AfterID = candidate.ID
		if !candidates.HasMore {
			break
		}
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
