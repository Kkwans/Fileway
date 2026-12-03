package fbhttp

import (
	"bytes"
	"database/sql"
	"encoding/json"
	"io"
	"net/http"
	"slices"
	"strings"
	"testing"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/mediaprovider"
	"github.com/Kkwans/nas-file-browser/backend/mediascan"
	"github.com/Kkwans/nas-file-browser/backend/mediatools"
)

func TestAutomaticMatchInputCarriesTitleWithoutEnablingUnbenchmarkedMatches(t *testing.T) {
	year := 2020
	item := mediaIdentificationResponse{StructureKind: "video", File: &mediaIdentificationFile{ParsedTitle: "Echo 2020 CC", Year: &year, DirectoryTitle: "Echo"}}
	input := automaticMatchInput(item, false)
	if input.Title != "Echo 2020 CC" || input.Year != 2020 || input.AllowTitleMatch || len(input.Aliases) != 1 || input.Aliases[0] != "Echo" {
		t.Fatalf("unexpected automatic input: %+v", input)
	}
}

func TestAutomaticMatchInputCarriesProbedDurationForTitleRecovery(t *testing.T) {
	year := 2001
	item := mediaIdentificationResponse{StructureKind: "video", File: &mediaIdentificationFile{
		ParsedTitle: "w是s姆", Year: &year,
		Technical: &mediatools.MediaObservation{DurationMs: 7_938_645, FormatTitle: "domp4电影"},
	}}
	input := automaticMatchInput(item, true)
	if input.DurationMs != 7_938_645 || input.FallbackTitle != "" {
		t.Fatalf("probed duration or invalid embedded title mishandled: %+v", input)
	}
}

func TestAutomaticMatchInputUsesEmbeddedTitleAsFallback(t *testing.T) {
	year := 2008
	item := mediaIdentificationResponse{StructureKind: "video", File: &mediaIdentificationFile{
		ParsedTitle: "b杰m·b顿q事", Year: &year,
		Technical: &mediatools.MediaObservation{FormatTitle: "本杰明·巴顿奇事.2008.BD1080p"},
	}}
	input := automaticMatchInput(item, true)
	if input.FallbackTitle != "本杰明·巴顿奇事" || input.FallbackYear != 2008 || input.Title != "b杰m·b顿q事" {
		t.Fatalf("embedded title fallback missing: %+v", input)
	}
	item.File.Technical.FormatTitle = "本杰明·巴顿奇事.2008.CC.1080p.国英双语.2008.CC.BD1080p.国英双语.中英双字"
	input = automaticMatchInput(item, true)
	if input.FallbackTitle != "本杰明·巴顿奇事" || input.FallbackYear != 2008 {
		t.Fatalf("repeated embedded year contaminated fallback title: %+v", input)
	}
	item.File.Technical.FormatTitle = "本杰明·巴顿奇事.2009.BD1080p"
	input = automaticMatchInput(item, true)
	if input.FallbackTitle != "" || input.FallbackYear != 0 {
		t.Fatalf("conflicting embedded year was accepted: %+v", input)
	}
}

func TestAutomaticMatchInputUsesContainerYear(t *testing.T) {
	item := mediaIdentificationResponse{StructureKind: "series", Title: "信号", Year: 2016}
	input := automaticMatchInput(item, true)
	if input.Year != 2016 || input.Title != "信号" {
		t.Fatalf("container year was not retained: %+v", input)
	}
}

func TestMediaIdentificationWithholdsUnverifiedSeriesFilenameYear(t *testing.T) {
	f := newMediaScanHTTPFixture(t)
	catalogFixtureWrite(t, f, "signal/tvshow.nfo", `<tvshow><title>信号</title><year>2016</year></tvshow>`)
	catalogFixtureWrite(t, f, "signal/信号.S01E01.mkv", "episode")
	catalogFixtureWrite(t, f, "signal/信号.S01E02.mkv", "episode")
	library, source := f.libraryAndSource(t)
	scanFixtureLibrary(t, f, library, source, "series-year-identification")
	items, _ := fixtureItems(t, f, f.owner.ID, library.ID, "")
	if len(items) == 0 || items[0].Kind != "episode" {
		t.Fatalf("episode items missing: %+v", items)
	}
	var seriesID string
	season, err := f.store.GetItemDetail(t.Context(), f.owner.ID, library.ID, items[0].ParentID)
	if err != nil {
		t.Fatal(err)
	}
	seriesID = season.Item.ParentID
	binding, err := f.store.GetLibrarySourceByID(t.Context(), f.owner.ID, source.ID)
	if err != nil {
		t.Fatal(err)
	}
	if err := f.store.WithTx(t.Context(), func(tx *sql.Tx) error {
		_, err := tx.Exec(`UPDATE item_field SET source='filename',input_id=NULL,source_binding_id=?,source_binding_epoch=? WHERE library_id=? AND item_id=? AND field IN ('title','year')`,
			binding.ID, binding.ProofEpoch, library.ID, seriesID)
		return err
	}); err != nil {
		t.Fatal(err)
	}
	detail := fixtureDetail(t, f, f.owner.ID, library.ID, seriesID)
	if _, visible := detail.Fields["year"]; visible {
		t.Fatalf("unverified series filename year was visible: %+v", detail.Fields)
	}
	response := f.call(t, f.owner.ID, http.MethodGet,
		"/api/media-library/v1/libraries/"+library.ID+"/items/"+seriesID+"/identification", nil)
	var identification mediaIdentificationResponse
	if response.Code != http.StatusOK || json.Unmarshal(response.Body.Bytes(), &identification) != nil {
		t.Fatalf("identification: %d %s", response.Code, response.Body)
	}
	if identification.Title != "信号" || identification.Year != 0 || identification.File != nil {
		t.Fatalf("unverified filename year was exposed: %+v", identification)
	}
	// The wire response intentionally does not disclose that a hidden year
	// exists. The HTTP handler's in-request evidence fence still prevents an
	// automatic match; JSON round-tripping cannot carry that private fence.
	if input := automaticMatchInput(identification, true); input.Year != 0 || input.Title != "信号" || input.Kind != mediaprovider.Series {
		t.Fatalf("unverified filename year became a premiere: %+v", input)
	}
}

func TestMediaIdentificationAssociatesDirectoryYearWithAuthorizedSeason(t *testing.T) {
	f := newMediaScanHTTPFixture(t)
	catalogFixtureWrite(t, f, "Loki (2023)/Loki.S02E01.mkv", "episode one")
	catalogFixtureWrite(t, f, "Loki (2023)/Loki.S02E02.mkv", "episode two")
	library, source := f.libraryAndSource(t)
	scanFixtureLibrary(t, f, library, source, "season-year-identification")
	items, _ := fixtureItems(t, f, f.owner.ID, library.ID, "")
	if len(items) == 0 {
		t.Fatal("missing episodes")
	}
	season, err := f.store.GetItemDetail(t.Context(), f.owner.ID, library.ID, items[0].ParentID)
	if err != nil {
		t.Fatal(err)
	}
	response := f.call(t, f.owner.ID, http.MethodGet, "/api/media-library/v1/libraries/"+library.ID+"/items/"+season.Item.ParentID+"/identification", nil)
	var identified mediaIdentificationResponse
	if response.Code != http.StatusOK || json.Unmarshal(response.Body.Bytes(), &identified) != nil {
		t.Fatalf("identification: %d %s", response.Code, response.Body)
	}
	input := automaticMatchInput(identified, true)
	if identified.YearScope != "season" || identified.SeasonYear != 2023 || identified.RequestedSeason == nil || *identified.RequestedSeason != 2 ||
		input.Year != 0 || input.SeasonYear != 2023 || input.SeasonNumber == nil || *input.SeasonNumber != 2 {
		t.Fatalf("season evidence not separated: identified=%+v input=%+v", identified, input)
	}
	if err := f.store.WithTx(t.Context(), func(tx *sql.Tx) error {
		_, err := tx.Exec(`UPDATE item_field SET locked=1 WHERE library_id=? AND item_id=? AND field='year'`, library.ID, season.Item.ParentID)
		return err
	}); err != nil {
		t.Fatal(err)
	}
	response = f.call(t, f.owner.ID, http.MethodGet, "/api/media-library/v1/libraries/"+library.ID+"/items/"+season.Item.ParentID+"/identification", nil)
	var locked mediaIdentificationResponse
	if response.Code != http.StatusOK || json.Unmarshal(response.Body.Bytes(), &locked) != nil || locked.YearScope != "unresolved" ||
		!slices.Contains(locked.ProtectedFields, "year") || !slices.Contains(automaticMatchInput(locked, true).Ambiguities, "series_year_scope_unknown") {
		t.Fatalf("locked year was reinterpreted or hidden: %d %s", response.Code, response.Body)
	}
}

func TestAutomaticMatchInputCarriesSeriesFilenameAliases(t *testing.T) {
	item := mediaIdentificationResponse{StructureKind: "series", Title: "迷醉", Aliases: []string{"Euphoria"}}
	input := automaticMatchInput(item, true)
	if input.Title != "迷醉" || len(input.Aliases) != 1 || input.Aliases[0] != "Euphoria" {
		t.Fatalf("series filename alias missing: %+v", input)
	}
}

func TestAutomaticMatchInputIgnoresUnusedDirectoryIssues(t *testing.T) {
	year := 2017
	item := mediaIdentificationResponse{StructureKind: "video", File: &mediaIdentificationFile{
		ParsedTitle: "Blade Runner 2049", Year: &year, DirectoryTitle: "银翼杀手2049",
		DirectoryIssues: []string{"directory_multiple_years"},
	}}
	input := automaticMatchInput(item, true)
	if len(input.Ambiguities) != 0 || input.Title != "Blade Runner 2049" || input.Year != 2017 {
		t.Fatalf("complete filename inherited unused directory issues: %+v", input)
	}
	item.File.ParsedTitle = ""
	input = automaticMatchInput(item, true)
	if len(input.Ambiguities) != 1 || input.Ambiguities[0] != "directory_multiple_years" || input.Title != "银翼杀手2049" {
		t.Fatalf("required directory evidence lost its issues: %+v", input)
	}
}

func TestAutomaticTitleMatchDefaultsOnWithExplicitOptOut(t *testing.T) {
	t.Setenv("FILEWAY_MEDIA_AUTO_TITLE_MATCH", "")
	if !mediaAutoTitleMatchEnabled() {
		t.Fatal("benchmarked conservative title matching must default on")
	}
	t.Setenv("FILEWAY_MEDIA_AUTO_TITLE_MATCH", "0")
	if mediaAutoTitleMatchEnabled() {
		t.Fatal("explicit opt-out was ignored")
	}
	t.Setenv("FILEWAY_MEDIA_AUTO_TITLE_MATCH", "1")
	year := 2020
	item := mediaIdentificationResponse{StructureKind: "video", File: &mediaIdentificationFile{ParsedTitle: "Echo", Year: &year}}
	input := automaticMatchInput(item, mediaAutoTitleMatchEnabled())
	if !input.AllowTitleMatch {
		t.Fatal("explicit gate did not enable conservative title input")
	}
}

func TestAutomaticMatchInputSkipsEpisodesWithoutParent(t *testing.T) {
	item := mediaIdentificationResponse{StructureKind: "video", File: &mediaIdentificationFile{ParsedTitle: "信号", TypeHint: "episode"}}
	input := automaticMatchInput(item, true)
	if reason := automaticMatchSkipReason(input); reason != "episode_requires_parent" {
		t.Fatalf("episode skip reason = %q", reason)
	}
	item.File.TypeHint = "unknown"
	if reason := automaticMatchSkipReason(automaticMatchInput(item, true)); reason != "" {
		t.Fatalf("normal movie was skipped: %q", reason)
	}
}

func TestAutomaticMatchInputSkipsStructuralEpisodesWithoutFilenameHint(t *testing.T) {
	item := mediaIdentificationResponse{StructureKind: "episode", File: &mediaIdentificationFile{ParsedTitle: "秘密森林2", TypeHint: "unknown"}}
	if reason := automaticMatchSkipReason(automaticMatchInput(item, true)); reason != "episode_requires_parent" {
		t.Fatalf("structural episode skip reason = %q", reason)
	}
}

func TestAutomaticMatchInputIgnoresGenericMediaDirectoryAlias(t *testing.T) {
	for _, directory := range []string{"Movie", "Movies", "Film", "影视", "电影", "视频", "TV", "剧集"} {
		item := mediaIdentificationResponse{StructureKind: "video", File: &mediaIdentificationFile{ParsedTitle: "蜘蛛侠：英雄无归", DirectoryTitle: directory}}
		input := automaticMatchInput(item, true)
		if len(input.Aliases) != 0 || input.Title != "蜘蛛侠：英雄无归" {
			t.Fatalf("generic directory %q became title evidence: %+v", directory, input)
		}
	}
	item := mediaIdentificationResponse{StructureKind: "video", File: &mediaIdentificationFile{DirectoryTitle: "Movie"}}
	input := automaticMatchInput(item, true)
	if input.Title != "" || len(input.Ambiguities) != 1 || input.Ambiguities[0] != "missing_title" {
		t.Fatalf("generic directory became a fallback title: %+v", input)
	}
}

func TestAutomaticMatchInputAddsMixedLanguageAliases(t *testing.T) {
	item := mediaIdentificationResponse{StructureKind: "video", File: &mediaIdentificationFile{ParsedTitle: "The Notebook 恋恋笔记本", DirectoryTitle: "Noisy folder"}}
	input := automaticMatchInput(item, false)
	if len(input.Aliases) != 3 || input.Aliases[0] != "The Notebook" || input.Aliases[1] != "恋恋笔记本" || input.Aliases[2] != "Noisy folder" {
		t.Fatalf("mixed-language aliases missing: %+v", input)
	}
}

func TestAutomaticMatchInputSplitsMixedDirectoryAliases(t *testing.T) {
	year := 2022
	item := mediaIdentificationResponse{StructureKind: "video", File: &mediaIdentificationFile{
		ParsedTitle: "Return to Dust", Year: &year, DirectoryTitle: "隐入尘烟 Return to Dust",
	}}
	input := automaticMatchInput(item, true)
	if len(input.Aliases) != 2 || input.Aliases[0] != "隐入尘烟" || input.Aliases[1] != "Return to Dust" {
		t.Fatalf("mixed directory aliases were not split: %+v", input)
	}
}

func TestAutomaticMatchInputUsesSingleDirectoryAliasDirectly(t *testing.T) {
	year := 1997
	item := mediaIdentificationResponse{StructureKind: "video", File: &mediaIdentificationFile{
		ParsedTitle: "Chang", Year: &year, DirectoryTitle: "娼",
	}}
	input := automaticMatchInput(item, true)
	if !slices.Contains(input.Aliases, "娼") {
		t.Fatalf("single directory alias was dropped: %#v", input)
	}
}

func TestMediaIdentificationUsesDirectoryYearWithoutOverwritingFilename(t *testing.T) {
	f := newMediaScanHTTPFixture(t)
	catalogFixtureWrite(t, f, "Echo (2020) 1080p/film.mkv", "owned video")
	library, source := f.libraryAndSource(t)
	scanFixtureLibrary(t, f, library, source, "directory-year-scan")
	items, _ := fixtureItems(t, f, f.owner.ID, library.ID, "")
	if len(items) != 1 {
		t.Fatalf("fixture item count: %d", len(items))
	}
	base := "/api/media-library/v1/libraries/" + library.ID + "/items/" + items[0].ID
	response := f.call(t, f.owner.ID, http.MethodGet, base+"/identification", nil)
	var identified mediaIdentificationResponse
	if response.Code != http.StatusOK || json.Unmarshal(response.Body.Bytes(), &identified) != nil || identified.File == nil {
		t.Fatalf("identification: %d %s", response.Code, response.Body)
	}
	input := automaticMatchInput(identified, false)
	if identified.File.Year != nil || identified.File.DirectoryYear == nil || *identified.File.DirectoryYear != 2020 || input.Year != 2020 {
		t.Fatalf("directory year was not retained independently: file=%+v input=%+v", identified.File, input)
	}
}

func TestAutomaticMatchInputCarriesNumericMultipartEvidence(t *testing.T) {
	year := 1997
	item := mediaIdentificationResponse{StructureKind: "video", File: &mediaIdentificationFile{
		ParsedTitle: "Chang", Year: &year, Parts: []int{1}, Ambiguities: []string{"part_requires_confirmation"},
	}}
	input := automaticMatchInput(item, true)
	if len(input.Parts) != 1 || input.Parts[0] != 1 || len(input.Ambiguities) != 1 || input.Ambiguities[0] != "part_requires_confirmation" {
		t.Fatalf("numeric multipart evidence lost: %+v", input)
	}
}

func TestMediaIdentificationKeepsMultipartEvidenceWithoutBlockingIdentity(t *testing.T) {
	f := newMediaScanHTTPFixture(t)
	catalogFixtureWrite(t, f, "Chang 1997 Dvdrip Xvid Ac3.5.1Ch Cd1-Waf.avi", "owned video")
	library, source := f.libraryAndSource(t)
	scanFixtureLibrary(t, f, library, source, "multipart-identity-scan")
	items, _ := fixtureItems(t, f, f.owner.ID, library.ID, "")
	if len(items) != 1 {
		t.Fatalf("fixture item count: %d", len(items))
	}
	base := "/api/media-library/v1/libraries/" + library.ID + "/items/" + items[0].ID
	response := f.call(t, f.owner.ID, http.MethodGet, base+"/identification", nil)
	var identified mediaIdentificationResponse
	if response.Code != http.StatusOK || json.Unmarshal(response.Body.Bytes(), &identified) != nil || identified.File == nil {
		t.Fatalf("identification: %d %s", response.Code, response.Body)
	}
	if identified.MatchState != "unmatched" || len(identified.File.Parts) != 1 || identified.File.Parts[0] != 1 ||
		len(identified.File.Ambiguities) != 1 || identified.File.Ambiguities[0] != "part_requires_confirmation" {
		t.Fatalf("multipart identity evidence was not retained: item=%+v file=%+v", identified, identified.File)
	}
	input := automaticMatchInput(identified, true)
	if len(input.Parts) != 1 || input.Parts[0] != 1 {
		t.Fatalf("identification lost numeric part: %+v", input)
	}
}

func TestMediaMatchFillFiltersByProbedDurationBeforeProviderTraffic(t *testing.T) {
	f := newMediaScanHTTPFixture(t)
	catalogFixtureWrite(t, f, "Short [tmdb-movie-42].mkv", "owned video")
	catalogFixtureWrite(t, f, "Boundary [tmdb-movie-43].mkv", "owned video")
	catalogFixtureWrite(t, f, "Unknown [tmdb-movie-44].mkv", "owned video")
	catalogFixtureWrite(t, f, "Eligible [tmdb-movie-45].mkv", "owned video")
	catalogFixtureWrite(t, f, "Short Cd1 [tmdb-movie-46].mkv", "owned video")
	library, source := f.libraryAndSource(t)
	scanFixtureLibrary(t, f, library, source, "duration-filter-scan")
	owner := f.owner.ID
	items, _ := fixtureItems(t, f, owner, library.ID, "")
	if len(items) != 5 {
		t.Fatalf("fixture item count: %d", len(items))
	}
	durations := map[string]int64{"Short": 59*60_000 + 59_999, "Boundary": 60 * 60_000, "Eligible": 120 * 60_000}
	for _, item := range items {
		detail := fixtureDetail(t, f, owner, library.ID, item.ID)
		if strings.HasPrefix(detail.Item.Title, "Unknown") {
			if err := f.store.WithTx(t.Context(), func(tx *sql.Tx) error {
				_, err := tx.ExecContext(t.Context(), `UPDATE identification_evidence SET evidence_json=json_remove(evidence_json,'$.durationMs','$.durationSourceVersion')
WHERE source_file_id IN (SELECT v.source_file_id FROM variant v JOIN edition e ON e.id=v.edition_id AND e.library_id=v.library_id WHERE e.library_id=? AND e.item_id=?)`, library.ID, item.ID)
				return err
			}); err != nil {
				t.Fatal(err)
			}
		}
		if strings.HasPrefix(detail.Item.Title, "Short Cd1") {
			if err := f.store.WithTx(t.Context(), func(tx *sql.Tx) error {
				_, err := tx.ExecContext(t.Context(), `UPDATE identification_evidence SET evidence_json=json_set(evidence_json,'$.durationMs',?,'$.durationSourceVersion',(SELECT source_version FROM source_file WHERE id=identification_evidence.source_file_id))
WHERE source_file_id IN (SELECT v.source_file_id FROM variant v JOIN edition e ON e.id=v.edition_id AND e.library_id=v.library_id WHERE e.library_id=? AND e.item_id=?)`, int64(30*60_000), library.ID, item.ID)
				return err
			}); err != nil {
				t.Fatal(err)
			}
		}
		for prefix, duration := range durations {
			if !strings.HasPrefix(detail.Item.Title, prefix) || strings.HasPrefix(detail.Item.Title, "Short Cd1") {
				continue
			}
			if err := f.store.WithTx(t.Context(), func(tx *sql.Tx) error {
				_, err := tx.ExecContext(t.Context(), `UPDATE identification_evidence SET evidence_json=json_set(evidence_json,'$.durationMs',?,'$.durationSourceVersion',(SELECT source_version FROM source_file WHERE id=identification_evidence.source_file_id))
WHERE source_file_id IN (SELECT v.source_file_id FROM variant v JOIN edition e ON e.id=v.edition_id AND e.library_id=v.library_id WHERE e.library_id=? AND e.item_id=?)`, duration, library.ID, item.ID)
				return err
			}); err != nil {
				t.Fatal(err)
			}
		}
	}
	conn, err := medialibrary.ProviderConnectionID(owner, "duration-filter-provider")
	if err != nil {
		t.Fatal(err)
	}
	vault, err := mediaprovider.NewCredentialVault(bytes.Repeat([]byte{13}, 32))
	if err != nil {
		t.Fatal(err)
	}
	scope, err := medialibrary.ProviderCredentialContext(conn)
	if err != nil {
		t.Fatal(err)
	}
	sealed, fingerprint, err := vault.Seal(scope, "fixture-duration-token")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := f.store.PutProviderConnection(t.Context(), owner, false, conn, "user", "duration-filter-provider", 0,
		medialibrary.SealedProviderCredential{Ciphertext: sealed, Fingerprint: fingerprint}); err != nil {
		t.Fatal(err)
	}
	f.h.storage.MediaProviderVault = vault
	outbound := 0
	f.h.storage.TMDBHTTPClient = &http.Client{Transport: matchTestTransport(func(r *http.Request) (*http.Response, error) {
		outbound++
		if r.URL.Path != "/3/movie/45" && r.URL.Path != "/3/movie/46" || r.URL.Query().Has("query") {
			t.Errorf("filtered item reached provider: %s", r.URL)
		}
		id, title := "45", "Eligible"
		if r.URL.Path == "/3/movie/46" {
			id, title = "46", "Short Cd1"
		}
		return &http.Response{StatusCode: http.StatusOK, Header: make(http.Header), Body: io.NopCloser(strings.NewReader(
			`{"id":` + id + `,"title":"` + title + `","release_date":"2020-09-01","overview":"Allowed by duration"}`))}, nil
	})}
	if _, err := f.store.SetLibraryMetadataPolicy(t.Context(), owner, library.ID, "duration-filter-policy", 0,
		medialibrary.LibraryMetadataPolicy{Mode: medialibrary.MetadataLocalFirst, ConnectionID: conn, MovieMinMinutes: 90, SeriesMinMinutes: 15}); err != nil {
		t.Fatal(err)
	}
	for _, item := range items {
		base := "/api/media-library/v1/libraries/" + library.ID + "/items/" + item.ID
		identified := f.call(t, owner, http.MethodGet, base+"/identification", nil)
		var identification mediaIdentificationResponse
		if identified.Code != http.StatusOK || json.Unmarshal(identified.Body.Bytes(), &identification) != nil || identification.File == nil {
			t.Fatalf("identification: %d %s", identified.Code, identified.Body)
		}
		body := map[string]any{"operationId": "duration-fill-" + item.ID, "itemRevision": identification.ItemRevision, "structureRevision": identification.StructureRevision}
		response := f.call(t, owner, http.MethodPost, base+"/match-fill", body)
		if response.Code != http.StatusOK {
			t.Fatalf("fill: %d %s", response.Code, response.Body)
		}
		title := identification.File.ParsedTitle
		switch {
		case strings.HasPrefix(title, "Short Cd1"):
			if !strings.Contains(response.Body.String(), `"state":"matched"`) {
				t.Fatalf("partial multipart duration was filtered: %s", response.Body)
			}
		case strings.HasPrefix(title, "Short"), strings.HasPrefix(title, "Boundary"):
			if !strings.Contains(response.Body.String(), `"state":"skipped"`) || !strings.Contains(response.Body.String(), `"reason":"movie_below_minimum_duration"`) {
				t.Fatalf("short movie was not filtered: %s", response.Body)
			}
		case strings.HasPrefix(title, "Unknown"):
			if !strings.Contains(response.Body.String(), `"state":"needs_review"`) || !strings.Contains(response.Body.String(), `"reason":"duration_unknown"`) {
				t.Fatalf("unknown duration was not held for review: %s", response.Body)
			}
		case strings.HasPrefix(title, "Eligible"):
			if !strings.Contains(response.Body.String(), `"state":"matched"`) {
				t.Fatalf("eligible movie was filtered: %s", response.Body)
			}
		default:
			t.Fatalf("unexpected fixture title: %q", title)
		}
	}
	if outbound != 2 {
		t.Fatalf("provider request count: %d", outbound)
	}
}

func TestMediaMatchFillDryRunReturnsDecisionWithoutPersisting(t *testing.T) {
	t.Setenv("FILEWAY_MEDIA_AUTO_TITLE_MATCH", "0")
	f := newMediaScanHTTPFixture(t)
	catalogFixtureWrite(t, f, "Echo (2020) [tmdb-movie-42].mkv", "owned video")
	library, source := f.libraryAndSource(t)
	scanFixtureLibrary(t, f, library, source, "dry-run-fixture-scan")
	owner := f.owner.ID
	items, _ := fixtureItems(t, f, owner, library.ID, "")
	if len(items) != 1 {
		t.Fatalf("fixture item count: %d", len(items))
	}
	conn, err := medialibrary.ProviderConnectionID(owner, "dry-run-fixture")
	if err != nil {
		t.Fatal(err)
	}
	vault, err := mediaprovider.NewCredentialVault(bytes.Repeat([]byte{14}, 32))
	if err != nil {
		t.Fatal(err)
	}
	scope, err := medialibrary.ProviderCredentialContext(conn)
	if err != nil {
		t.Fatal(err)
	}
	sealed, fingerprint, err := vault.Seal(scope, "fixture-dry-run-token")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := f.store.PutProviderConnection(t.Context(), owner, false, conn, "user", "dry-run-fixture", 0,
		medialibrary.SealedProviderCredential{Ciphertext: sealed, Fingerprint: fingerprint}); err != nil {
		t.Fatal(err)
	}
	f.h.storage.MediaProviderVault = vault
	outbound := 0
	f.h.storage.TMDBHTTPClient = &http.Client{Transport: matchTestTransport(func(r *http.Request) (*http.Response, error) {
		outbound++
		if r.URL.Path != "/3/movie/42" || r.URL.Query().Has("query") || r.Header.Get("Authorization") != "Bearer fixture-dry-run-token" {
			t.Errorf("unexpected automatic provider request: %s", r.URL)
		}
		return &http.Response{StatusCode: http.StatusOK, Header: make(http.Header), Body: io.NopCloser(strings.NewReader(
			`{"id":42,"title":"Echo","release_date":"2020-09-01","overview":"Dry-run only"}`))}, nil
	})}
	configuredPolicy := medialibrary.LibraryMetadataPolicy{Mode: medialibrary.MetadataLocalFirst, ConnectionID: conn}
	policy, err := f.store.SetLibraryMetadataPolicy(t.Context(), owner, library.ID, "allow-dry-run", 0, configuredPolicy)
	if err != nil {
		t.Fatal(err)
	}
	base := "/api/media-library/v1/libraries/" + library.ID + "/items/" + items[0].ID
	identified := f.call(t, owner, http.MethodGet, base+"/identification", nil)
	var identification mediaIdentificationResponse
	if identified.Code != http.StatusOK || json.Unmarshal(identified.Body.Bytes(), &identification) != nil {
		t.Fatalf("identification: %d %s", identified.Code, identified.Body)
	}
	input := map[string]any{"operationId": "dry-run-decision", "itemRevision": identification.ItemRevision,
		"structureRevision": identification.StructureRevision, "dryRun": true}
	if hidden := f.call(t, f.viewer.ID, http.MethodPost, base+"/match-fill", input); hidden.Code != http.StatusNotFound {
		t.Fatalf("hidden library dry-run: %d %s", hidden.Code, hidden.Body)
	}
	currentLibrary, err := f.store.GetLibrary(t.Context(), owner, library.ID)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := f.store.GrantMember(t.Context(), owner, library.ID, currentLibrary.Revision, f.viewer.ID, medialibrary.RoleViewer); err != nil {
		t.Fatal(err)
	}
	if denied := f.call(t, f.viewer.ID, http.MethodPost, base+"/match-fill", input); denied.Code != http.StatusNotFound ||
		!strings.Contains(denied.Body.String(), `"code":"not_found_or_forbidden"`) {
		t.Fatalf("viewer dry-run: %d %s", denied.Code, denied.Body)
	}
	response := f.call(t, owner, http.MethodPost, base+"/match-fill", input)
	if response.Code != http.StatusOK {
		t.Fatalf("dry-run fill: %d %s", response.Code, response.Body)
	}
	var result fillMatchResult
	if err := json.Unmarshal(response.Body.Bytes(), &result); err != nil {
		t.Fatal(err)
	}
	if result.State != "matched" || result.Match != nil || result.Decision == nil {
		t.Fatalf("dry-run result: %+v", result)
	}
	decision := result.Decision
	if decision.Provider != "tmdb" || decision.Kind != "movie" || decision.ExternalID != "42" ||
		decision.Title != "Echo" || decision.Year != "2020" || decision.Language != "zh-CN" ||
		decision.ItemRevision != identification.ItemRevision || decision.StructureRevision != identification.StructureRevision ||
		decision.PolicyRevision != policy.Revision || decision.LocalRulesRevision != mediascan.LocalRulesRevision ||
		decision.AutoTitleMatch || len(decision.Evidence) == 0 || len(decision.Candidates) != 1 ||
		decision.Candidates[0].Provider != "tmdb" || decision.Candidates[0].Kind != "movie" ||
		decision.Candidates[0].ExternalID != "42" {
		t.Fatalf("dry-run decision: %+v", decision)
	}
	detail := fixtureDetail(t, f, owner, library.ID, items[0].ID)
	if detail.OnlineMatch != nil || detail.Item.Revision != identification.ItemRevision {
		t.Fatalf("dry-run changed catalog: %+v", detail)
	}
	var receipts int
	if err := f.store.WithTx(t.Context(), func(tx *sql.Tx) error {
		return tx.QueryRowContext(t.Context(), `SELECT count(*) FROM operation_receipt WHERE actor_user_id=? AND operation_id=?`, owner, "dry-run-decision").Scan(&receipts)
	}); err != nil {
		t.Fatal(err)
	}
	if receipts != 0 {
		t.Fatalf("dry-run created %d receipts", receipts)
	}
	delete(input, "dryRun")
	persisted := f.call(t, owner, http.MethodPost, base+"/match-fill", input)
	if persisted.Code != http.StatusOK || !strings.Contains(persisted.Body.String(), `"state":"matched"`) {
		t.Fatalf("default fill after dry-run: %d %s", persisted.Code, persisted.Body)
	}
	if detail := fixtureDetail(t, f, owner, library.ID, items[0].ID); detail.OnlineMatch == nil || detail.Fields["plot"].Values[0] != "Dry-run only" {
		t.Fatalf("default fill did not persist: %+v", detail)
	}
	matched := f.call(t, owner, http.MethodGet, base+"/identification", nil)
	if matched.Code != http.StatusOK || json.Unmarshal(matched.Body.Bytes(), &identification) != nil {
		t.Fatalf("matched identification: %d %s", matched.Code, matched.Body)
	}
	input["operationId"] = "dry-run-existing-match"
	input["itemRevision"] = identification.ItemRevision
	input["dryRun"] = true
	shadow := f.call(t, owner, http.MethodPost, base+"/match-fill", input)
	if shadow.Code != http.StatusOK {
		t.Fatalf("shadow existing match: %d %s", shadow.Code, shadow.Body)
	}
	var shadowResult fillMatchResult
	if err := json.Unmarshal(shadow.Body.Bytes(), &shadowResult); err != nil {
		t.Fatal(err)
	}
	if shadowResult.State != "matched" || shadowResult.Match != nil || shadowResult.Decision == nil ||
		shadowResult.Decision.ExternalID != "42" || shadowResult.Decision.ItemRevision != identification.ItemRevision {
		t.Fatalf("shadow existing match result: %+v", shadowResult)
	}
	if detail := fixtureDetail(t, f, owner, library.ID, items[0].ID); detail.OnlineMatch == nil || detail.Item.Revision != identification.ItemRevision {
		t.Fatalf("shadow existing match changed catalog: %+v", detail)
	}
	if outbound != 3 {
		t.Fatalf("provider request count: %d", outbound)
	}
}

func TestMediaMatchFillRespectsExplicitIdentityAndReplays(t *testing.T) {
	t.Setenv("FILEWAY_MEDIA_AUTO_TITLE_MATCH", "0")
	f := newMediaScanHTTPFixture(t)
	catalogFixtureWrite(t, f, "Echo (2020) [tmdb-movie-42].mkv", "owned video")
	catalogFixtureWrite(t, f, "Remake (1998).mkv", "owned video")
	library, source := f.libraryAndSource(t)
	scanFixtureLibrary(t, f, library, source, "auto-fixture-scan")
	owner := f.owner.ID
	items, _ := fixtureItems(t, f, owner, library.ID, "")
	if len(items) != 2 {
		t.Fatalf("fixture item count: %d", len(items))
	}
	conn, err := medialibrary.ProviderConnectionID(owner, "fill-fixture")
	if err != nil {
		t.Fatal(err)
	}
	vault, err := mediaprovider.NewCredentialVault(bytes.Repeat([]byte{12}, 32))
	if err != nil {
		t.Fatal(err)
	}
	scope, err := medialibrary.ProviderCredentialContext(conn)
	if err != nil {
		t.Fatal(err)
	}
	sealed, fingerprint, err := vault.Seal(scope, "fixture-fill-token")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := f.store.PutProviderConnection(t.Context(), owner, false, conn, "user", "fill-fixture", 0,
		medialibrary.SealedProviderCredential{Ciphertext: sealed, Fingerprint: fingerprint}); err != nil {
		t.Fatal(err)
	}
	f.h.storage.MediaProviderVault = vault
	var outbound int
	f.h.storage.TMDBHTTPClient = &http.Client{Transport: matchTestTransport(func(r *http.Request) (*http.Response, error) {
		outbound++
		if r.URL.Path != "/3/movie/42" || r.URL.Query().Has("query") || r.Header.Get("Authorization") != "Bearer fixture-fill-token" {
			t.Error("unexpected automatic provider request")
		}
		return &http.Response{StatusCode: http.StatusOK, Header: make(http.Header), Body: io.NopCloser(strings.NewReader(
			`{"id":42,"title":"Echo","release_date":"2020-09-01","overview":"Saved automatically"}`))}, nil
	})}
	for _, item := range items {
		base := "/api/media-library/v1/libraries/" + library.ID + "/items/" + item.ID
		identified := f.call(t, owner, http.MethodGet, base+"/identification", nil)
		var identification mediaIdentificationResponse
		if identified.Code != http.StatusOK || json.Unmarshal(identified.Body.Bytes(), &identification) != nil || identification.File == nil {
			t.Fatalf("identification: %d %s", identified.Code, identified.Body)
		}
		input := map[string]any{"operationId": "fill-" + item.ID, "itemRevision": identification.ItemRevision, "structureRevision": identification.StructureRevision}
		if len(identification.File.ProviderIDs) == 0 {
			if response := f.call(t, owner, http.MethodPost, base+"/match-fill", input); response.Code != http.StatusOK || !strings.Contains(response.Body.String(), `"state":"local_only"`) {
				t.Fatalf("offline fill: %d %s", response.Code, response.Body)
			}
		}
	}
	policy := medialibrary.LibraryMetadataPolicy{Mode: medialibrary.MetadataLocalFirst, ConnectionID: conn}
	if _, err := f.store.SetLibraryMetadataPolicy(t.Context(), owner, library.ID, "allow-fill", 0, policy); err != nil {
		t.Fatal(err)
	}
	for _, item := range items {
		base := "/api/media-library/v1/libraries/" + library.ID + "/items/" + item.ID
		identified := f.call(t, owner, http.MethodGet, base+"/identification", nil)
		var identification mediaIdentificationResponse
		if identified.Code != http.StatusOK || json.Unmarshal(identified.Body.Bytes(), &identification) != nil {
			t.Fatalf("identification: %d %s", identified.Code, identified.Body)
		}
		input := map[string]any{"operationId": "fill-" + item.ID, "itemRevision": identification.ItemRevision, "structureRevision": identification.StructureRevision}
		response := f.call(t, owner, http.MethodPost, base+"/match-fill", input)
		if response.Code != http.StatusOK {
			t.Fatalf("fill: %d %s", response.Code, response.Body)
		}
		if strings.HasPrefix(identification.File.ParsedTitle, "Remake") {
			if !strings.Contains(response.Body.String(), `"reason":"typed_identifier_required"`) {
				t.Fatalf("title-only item: %s", response.Body)
			}
			continue
		}
		if !strings.Contains(response.Body.String(), `"state":"matched"`) {
			t.Fatalf("typed movie: %s", response.Body)
		}
		if replay := f.call(t, owner, http.MethodPost, base+"/match-fill", input); replay.Code != http.StatusOK || replay.Body.String() != response.Body.String() {
			t.Fatalf("typed movie replay: %d %s", replay.Code, replay.Body)
		}
		if detail := fixtureDetail(t, f, owner, library.ID, item.ID); detail.OnlineMatch == nil || detail.Fields["plot"].Values[0] != "Saved automatically" {
			t.Fatalf("automatic match was not persisted: %+v", detail.OnlineMatch)
		}
		var matched mediaIdentificationResponse
		current := f.call(t, owner, http.MethodGet, base+"/identification", nil)
		if current.Code != http.StatusOK || json.Unmarshal(current.Body.Bytes(), &matched) != nil || matched.UndoMatchRevision < 1 {
			t.Fatalf("undo capability: %d %s", current.Code, current.Body)
		}
		undo := map[string]any{"operationId": "undo-match", "itemRevision": matched.ItemRevision, "structureRevision": matched.StructureRevision, "matchRevision": matched.UndoMatchRevision}
		path := base + "/match-confirmation/undo"
		if rejected := f.call(t, f.viewer.ID, http.MethodPost, path, undo); rejected.Code != http.StatusNotFound {
			t.Fatalf("unauthorized undo: %d", rejected.Code)
		}
		undone := f.call(t, owner, http.MethodPost, path, undo)
		if undone.Code != http.StatusOK || !strings.Contains(undone.Body.String(), `"restored":false`) {
			t.Fatalf("undo: %d %s", undone.Code, undone.Body)
		}
		if replay := f.call(t, owner, http.MethodPost, path, undo); replay.Code != http.StatusOK || replay.Body.String() != undone.Body.String() {
			t.Fatalf("undo replay: %d %s", replay.Code, replay.Body)
		}
		undo["operationId"] = "stale-undo"
		if stale := f.call(t, owner, http.MethodPost, path, undo); stale.Code != http.StatusConflict {
			t.Fatalf("stale undo: %d %s", stale.Code, stale.Body)
		}
		detail := fixtureDetail(t, f, owner, library.ID, item.ID)
		if detail.OnlineMatch != nil || detail.Item.Revision <= matched.ItemRevision {
			t.Fatalf("undone item: %+v", detail.Item)
		}
		input["operationId"], input["itemRevision"] = "fill-after-undo", detail.Item.Revision
		if fill := f.call(t, owner, http.MethodPost, base+"/match-fill", input); fill.Code != http.StatusOK || !strings.Contains(fill.Body.String(), "manual_review_required") {
			t.Fatalf("would rematch manually undone item: %d %s", fill.Code, fill.Body)
		}
	}
	if outbound != 1 {
		t.Fatalf("provider request count: %d", outbound)
	}
}
