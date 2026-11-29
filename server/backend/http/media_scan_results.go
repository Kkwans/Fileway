package fbhttp

import (
	"net/http"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/gorilla/mux"
)

func mediaScanFileResultsHandler(w http.ResponseWriter, r *http.Request, d *data) (int, error) {
	library, err := itemLibrary(r, d)
	if err != nil {
		return catalogError(w, err)
	}
	scan, err := d.store.MediaLibrary.GetScan(r.Context(), d.user.ID, mux.Vars(r)["scanId"])
	if err != nil {
		return catalogError(w, err)
	}
	if scan.LibraryID != library.ID {
		return catalogError(w, medialibrary.ErrNotFound)
	}
	limit, err := providerPageLimit(r)
	if err != nil {
		return catalogError(w, err)
	}
	outcome := r.URL.Query().Get("outcome")
	if outcome == "" {
		outcome = "all"
	}
	page, err := d.store.MediaLibrary.ListScanFileResults(r.Context(), d.user.ID, scan.ID, scan.Generation, outcome, r.URL.Query().Get("cursor"), limit)
	if err != nil {
		return catalogError(w, err)
	}
	w.Header().Set("Cache-Control", "no-store")
	return renderJSON(w, r, page)
}
