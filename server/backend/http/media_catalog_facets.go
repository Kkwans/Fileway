package fbhttp

import (
	"net/http"
	"sort"
	"strings"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"golang.org/x/text/unicode/norm"
)

type catalogFacet struct {
	ID    string `json:"id"`
	Label string `json:"label"`
}

type catalogFacets struct {
	Genres         []catalogFacet `json:"genres"`
	Countries      []catalogFacet `json:"countries"`
	StructureKinds []string       `json:"structureKinds"`
	PageState      string         `json:"pageState"`
	StateReason    string         `json:"stateReason,omitempty"`
	NextCursor     string         `json:"nextCursor,omitempty"`
	HasMore        bool           `json:"hasMore"`
	Revision       string         `json:"revision"`
}

var mediaCatalogFacetsHandler = catalogLibraryRead(func(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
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
	page, err := view.browseSnapshot(r.Context(), snapshot, req, r.URL.Query().Get("cursor"), true)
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
	result := catalogFacets{Genres: []catalogFacet{}, Countries: []catalogFacet{}, StructureKinds: []string{},
		PageState: page.PageState, StateReason: page.StateReason, NextCursor: page.NextCursor, HasMore: page.HasMore, Revision: page.Revision}
	if page.PageState == "ready" {
		genres, countries := map[string]string{}, map[string]string{}
		kinds := map[string]bool{}
		for _, card := range page.Items {
			kindMatches := req.Kind == "" || req.Kind == card.StructureKind
			genreMatches := req.Genre == "" || catalogFacetContains(card.ContentCategories, req.Genre)
			countryMatches := req.Country == "" || catalogFacetContains(card.Countries, req.Country)
			if genreMatches && countryMatches {
				kinds[card.StructureKind] = true
			}
			for _, pair := range []struct {
				values  []string
				target  map[string]string
				include bool
			}{{card.ContentCategories, genres, kindMatches && countryMatches}, {card.Countries, countries, kindMatches && genreMatches}} {
				if !pair.include {
					continue
				}
				for _, value := range pair.values {
					key := strings.ToLower(norm.NFKC.String(strings.TrimSpace(value)))
					if key != "" {
						if _, found := pair.target[key]; !found {
							pair.target[key] = value
						}
					}
				}
			}
		}
		for id, label := range genres {
			result.Genres = append(result.Genres, catalogFacet{ID: id, Label: label})
		}
		for id, label := range countries {
			result.Countries = append(result.Countries, catalogFacet{ID: id, Label: label})
		}
		sort.Slice(result.Genres, func(i, j int) bool { return result.Genres[i].ID < result.Genres[j].ID })
		sort.Slice(result.Countries, func(i, j int) bool { return result.Countries[i].ID < result.Countries[j].ID })
		for _, kind := range []string{"movie", "series", "video"} {
			if kinds[kind] {
				result.StructureKinds = append(result.StructureKinds, kind)
			}
		}
	}
	return renderJSON(w, r, result)
})
