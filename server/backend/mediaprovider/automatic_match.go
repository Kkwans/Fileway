package mediaprovider

import (
	"context"
	"encoding/json"
	"errors"
	"slices"
	"strconv"
	"strings"
	"unicode"
)

const (
	maxAutomaticTitleQueries    = 6
	maxAutomaticTitlePages      = 3
	maxAutomaticMatchCandidates = 20
)

// WorkIdentifier is a declaration from an authorized input. An empty Kind
// can contradict a typed declaration but cannot establish a work identity.
type WorkIdentifier struct {
	Kind Kind
	ExternalRef
}

type AutomaticMatchInput struct {
	Kind            Kind
	Year            int // Work premiere year, never a season or episode year.
	SeasonNumber    *int
	SeasonYear      int
	Title           string
	Aliases         []string
	FallbackTitle   string
	FallbackYear    int
	DurationMs      int64
	Parts           []int
	Region          string
	Identifiers     []WorkIdentifier
	Ambiguities     []string
	AllowTitleMatch bool
	// Incomplete is set if any relevant evidence remains unread or invisible.
	Incomplete bool
}

type AutomaticMatchState string

const (
	AutoMatched     AutomaticMatchState = "matched"
	AutoNeedsReview AutomaticMatchState = "needs_review"
	AutoNoMatch     AutomaticMatchState = "no_match"
)

type AutomaticMatch struct {
	State      AutomaticMatchState
	Reason     string
	Evidence   []string
	Candidates []MatchCandidate
	Document   Document
	Projection TMDBProjection
}

// ResolveAutomaticMatch verifies explicit, typed identifiers before a worker
// may obtain a document for persistence. A title or year is never sufficient to
// confirm identity. The caller revalidates authority and governing policy before
// each request through authorize and again in the transaction that saves it.
func (client *TMDBClient) ResolveAutomaticMatch(ctx context.Context, input AutomaticMatchInput, language string,
	authorize func(context.Context) error) (AutomaticMatch, error) {
	review := func(reason string) (AutomaticMatch, error) {
		return AutomaticMatch{State: AutoNeedsReview, Reason: reason}, nil
	}
	if input.Kind != Movie && input.Kind != Series {
		return review("unsupported_structure")
	}
	if input.SeasonNumber != nil && (input.Kind != Series || *input.SeasonNumber < 0 || *input.SeasonNumber > 999) ||
		input.SeasonYear < 0 || input.SeasonYear > 9999 || input.SeasonYear > 0 && (input.SeasonYear < 1000 || input.SeasonNumber == nil) {
		return review("invalid_season_evidence")
	}
	if input.Incomplete {
		return review("incomplete_evidence")
	}
	for _, ambiguity := range input.Ambiguities {
		switch ambiguity {
		case "missing_title":
		case "part_requires_confirmation":
			if input.Kind != Movie || len(input.Parts) == 0 {
				return review("ambiguous_evidence")
			}
		default:
			return review("ambiguous_evidence")
		}
	}
	seen := make(map[string]string)
	var tmdbID int64
	var external []ExternalRef
	for _, id := range input.Identifiers {
		if id.Kind != "" && id.Kind != input.Kind {
			return review("entity_type_conflict")
		}
		value := strings.TrimSpace(id.ID)
		if value == "" {
			continue
		}
		if id.Provider == "tmdb" {
			number, err := strconv.ParseInt(value, 10, 64)
			if err != nil || number < 1 || strings.HasPrefix(value, "+") {
				return review("invalid_identifier")
			}
			value = strconv.FormatInt(number, 10)
			if id.Kind != "" {
				tmdbID = number
			}
		}
		if previous := seen[id.Provider]; previous != "" && previous != value {
			return review("identifier_conflict")
		}
		seen[id.Provider] = value
		if id.Kind == "" {
			continue
		}
		ref := ExternalRef{Provider: id.Provider, ID: value}
		if id.Provider == "imdb" && !validTMDBIMDbWorkID(value) {
			return review("invalid_identifier")
		}
		if !slices.Contains(external, ref) && (id.Provider == "imdb" || id.Provider == "wikidata" || id.Provider == "tvdb" && input.Kind == Series) {
			external = append(external, ref)
		}
	}
	if authorize == nil {
		return AutomaticMatch{}, &Error{Code: InvalidRequest}
	}
	if tmdbID == 0 && len(external) == 0 {
		if !input.AllowTitleMatch {
			return review("typed_identifier_required")
		}
		result, err := client.resolveTitleMatch(ctx, input, language, authorize)
		if err != nil {
			return AutomaticMatch{}, err
		}
		if fallback := strings.TrimSpace(input.FallbackTitle); fallback != "" && (result.State == AutoNoMatch || result.Reason == "title_year_conflict") {
			fallbackInput := input
			fallbackInput.Title, fallbackInput.Year = fallback, input.FallbackYear
			fallbackInput.FallbackTitle, fallbackInput.FallbackYear = "", 0
			fallbackInput.Aliases = append([]string{input.Title}, input.Aliases...)
			result, err = client.resolveTitleMatch(ctx, fallbackInput, language, authorize)
			if err != nil {
				return AutomaticMatch{}, err
			}
			if result.State == AutoMatched {
				result.Evidence = append(result.Evidence, "embedded_title_match")
			}
		}
		if result.State == AutoMatched && len(input.Parts) > 0 {
			result.Evidence = append(result.Evidence, "multipart_identity_match")
		}
		if result.State == AutoNoMatch || result.Reason == "title_year_conflict" || result.Reason == "runtime_unknown" || result.Reason == "ambiguous_candidates" {
			if len(input.Parts) != 0 {
				return result, nil
			}
			if recovered, handled, err := client.resolveIncompleteMovieTitle(ctx, input, language, authorize); err != nil {
				return AutomaticMatch{}, err
			} else if handled {
				return recovered, nil
			}
		}
		return client.verifyAutomaticSeason(ctx, input, language, authorize, result)
	}
	entity := EntityRef{Provider: "tmdb", Kind: input.Kind, ID: tmdbID}
	for _, ref := range external {
		if err := authorize(ctx); err != nil {
			return AutomaticMatch{}, err
		}
		found, err := client.Find(ctx, ref, language)
		if err != nil {
			if providerErrorIs(err, NotFound) {
				return AutomaticMatch{State: AutoNoMatch, Reason: "identifier_not_found"}, nil
			}
			return AutomaticMatch{}, err
		}
		if len(found) == 0 {
			return AutomaticMatch{State: AutoNoMatch, Reason: "identifier_not_found"}, nil
		}
		if len(found) != 1 || found[0].Entity.Kind != input.Kind || entity.ID != 0 && entity != found[0].Entity {
			return review("identifier_conflict")
		}
		entity = found[0].Entity
	}
	if untypedTMDB := seen["tmdb"]; untypedTMDB != "" && untypedTMDB != strconv.FormatInt(entity.ID, 10) {
		return review("identifier_conflict")
	}
	if err := authorize(ctx); err != nil {
		return AutomaticMatch{}, err
	}
	document, err := client.Fetch(ctx, entity, FetchOptions{Language: language, Parts: []Part{Credits, ExternalIDs, Images}})
	if err != nil {
		if providerErrorIs(err, NotFound) {
			return AutomaticMatch{State: AutoNoMatch, Reason: "identifier_not_found"}, nil
		}
		return AutomaticMatch{}, err
	}
	projection, err := ProjectTMDB(document)
	if err != nil {
		return AutomaticMatch{}, err
	}
	if len(projection.Item.Fields["title"]) == 0 {
		return review("missing_provider_title")
	}
	if declared := seen["imdb"]; declared != "" {
		verified := false
		for _, id := range projection.Item.ExternalIDs {
			verified = verified || id.Provider == "imdb" && id.Value == declared
		}
		if !verified {
			return review("identifier_unverified")
		}
	}
	if year := projection.Item.Fields["year"]; input.Year > 0 && len(year) != 0 && year[0] != strconv.Itoa(input.Year) {
		return review("year_conflict")
	}
	result := AutomaticMatch{State: AutoMatched, Evidence: []string{"typed_identifier_match"},
		Candidates: []MatchCandidate{candidateFromDocument(document, projection, []string{"typed_identifier_match"})},
		Document:   document, Projection: projection}
	return client.verifyAutomaticSeason(ctx, input, language, authorize, result)
}

// Season evidence is checked only after the series itself was uniquely
// identified. It never chooses between multiple works or substitutes a season
// ID for the series ID.
func (client *TMDBClient) verifyAutomaticSeason(ctx context.Context, input AutomaticMatchInput, language string,
	authorize func(context.Context) error, result AutomaticMatch) (AutomaticMatch, error) {
	if result.State != AutoMatched || input.SeasonNumber == nil {
		return result, nil
	}
	if err := authorize(ctx); err != nil {
		return AutomaticMatch{}, err
	}
	document, err := client.FetchSeason(ctx, result.Document.Entity, *input.SeasonNumber, FetchOptions{Language: language})
	if err != nil {
		if providerErrorIs(err, NotFound) {
			return AutomaticMatch{State: AutoNeedsReview, Reason: "season_not_found", Candidates: result.Candidates}, nil
		}
		return AutomaticMatch{}, err
	}
	season, err := ProjectTMDBSeasonMetadata(document)
	if err != nil {
		return AutomaticMatch{}, err
	}
	if input.SeasonYear > 0 {
		if len(season.AirDate) < 4 {
			return AutomaticMatch{State: AutoNeedsReview, Reason: "season_year_unknown", Candidates: result.Candidates}, nil
		}
		year, _ := strconv.Atoi(season.AirDate[:4])
		if year != input.SeasonYear {
			return AutomaticMatch{State: AutoNeedsReview, Reason: "season_year_conflict", Candidates: result.Candidates}, nil
		}
		result.Evidence = append(result.Evidence, "season_year_match")
	}
	result.Evidence = append(result.Evidence, "season_number_verified")
	return result, nil
}

func (client *TMDBClient) resolveTitleMatch(ctx context.Context, input AutomaticMatchInput, language string,
	authorize func(context.Context) error) (result AutomaticMatch, err error) {
	title := strings.TrimSpace(input.Title)
	var documents []Document
	defer func() {
		if err != nil {
			return
		}
		candidates := RankCandidates(MatchHint{Kind: input.Kind, Title: title, Year: input.Year}, documents)
		if result.State == AutoMatched && result.Document.Entity.ID > 0 {
			selected := candidateFromDocument(result.Document, result.Projection, result.Evidence)
			filtered := candidates[:0]
			for _, candidate := range candidates {
				if candidate.Entity != selected.Entity {
					filtered = append(filtered, candidate)
				}
			}
			candidates = append([]MatchCandidate{selected}, filtered...)
		}
		if len(candidates) > maxAutomaticMatchCandidates {
			candidates = candidates[:maxAutomaticMatchCandidates]
		}
		result.Candidates = candidates
	}()
	review := func(reason string) (AutomaticMatch, error) {
		return AutomaticMatch{State: AutoNeedsReview, Reason: reason}, nil
	}
	if title == "" {
		return review("title_required")
	}
	if len(input.Parts) > 0 && input.Year <= 0 {
		return review("multipart_identity_requires_year")
	}
	queries := buildAutomaticMatchQueries(title, input.Aliases)
	fetchParts := []Part{Credits, ExternalIDs, Images}
	if input.Kind == Series {
		fetchParts = append(fetchParts, AlternativeTitles)
	}
	alternativeSearch := alternativeTitleSearchTitle(title) || len(input.Parts) > 0 && romanizedTitle(title)
	for _, query := range queries {
		if alternativeTitleSearchTitle(query) || len(input.Parts) > 0 && romanizedTitle(query) {
			fetchParts = append(fetchParts, AlternativeTitles)
			break
		}
	}
	var ranked []MatchCandidate
	var yearCandidates, directCandidates, adultYearCandidates []MatchCandidate
	eligible := make([]MatchCandidate, 0)
	unfilteredSearch := false
	searchComplete := true
queries:
	for _, query := range queries {
		pageLimit := 1
		if input.Year <= 0 {
			pageLimit = maxAutomaticTitlePages
		}
		for pageNumber := 1; pageNumber <= pageLimit; pageNumber++ {
			unfilteredSearch = false
			if err := authorize(ctx); err != nil {
				return AutomaticMatch{}, err
			}
			page, err := client.Search(ctx, SearchQuery{Kind: input.Kind, Title: query, Year: input.Year,
				Language: language, Region: input.Region, Page: pageNumber})
			if err != nil {
				return AutomaticMatch{}, err
			}
			if len(page.Items) == 0 && input.Year > 0 {
				if err := authorize(ctx); err != nil {
					return AutomaticMatch{}, err
				}
				page, err = client.Search(ctx, SearchQuery{Kind: input.Kind, Title: query,
					Language: language, Region: input.Region, Page: 1})
				if err != nil {
					return AutomaticMatch{}, err
				}
				unfilteredSearch = len(page.Items) != 0
			}
			documents = append(documents, page.Items...)
			searchComplete = searchComplete && page.TotalPages <= maxAutomaticTitlePages
			ranked = RankCandidates(MatchHint{Kind: input.Kind, Title: title, Year: input.Year}, documents)
			eligible = eligible[:0]
			for _, candidate := range ranked {
				direct := matchesAnyTitle(candidate, queries)
				if direct {
					directCandidates = append(directCandidates, candidate)
				}
				if input.Year > 0 && candidate.Year == input.Year {
					if direct {
						eligible = append(eligible, candidate)
					} else {
						yearCandidates = append(yearCandidates, candidate)
					}
				}
			}
			if len(eligible) != 0 {
				break queries
			}
			if input.Year > 0 || pageNumber >= page.TotalPages {
				break
			}
		}
	}
	adultFallback := false
	if len(directCandidates) == 0 && input.Year > 0 && input.Kind == Movie && input.DurationMs > 0 {
		for _, query := range queries {
			if err := authorize(ctx); err != nil {
				return AutomaticMatch{}, err
			}
			page, err := client.Search(ctx, SearchQuery{Kind: Movie, Title: query, Year: input.Year,
				Language: language, Region: input.Region, Page: 1, IncludeAdult: true})
			if err != nil {
				return AutomaticMatch{}, err
			}
			documents = append(documents, page.Items...)
			ranked = RankCandidates(MatchHint{Kind: Movie, Title: title, Year: input.Year}, documents)
			for _, candidate := range ranked {
				direct := matchesAnyTitle(candidate, []string{query})
				if candidate.Year != input.Year {
					continue
				}
				if direct {
					directCandidates = append(directCandidates, candidate)
					eligible = append(eligible, candidate)
				} else if alternativeSearch {
					adultYearCandidates = append(adultYearCandidates, candidate)
				}
			}
			adultFallback = len(directCandidates) != 0
			if len(eligible) == 0 && len(directCandidates) == 0 && alternativeSearch && len(adultYearCandidates) != 0 {
				eligible = append(eligible, adultYearCandidates[:min(len(adultYearCandidates), maxAutomaticTitleQueries)]...)
				adultFallback = true
			}
			if adultFallback {
				break
			}
		}
	}
	if len(eligible) == 0 && len(directCandidates) == 0 && input.Year > 0 && (alternativeSearch || input.Kind == Series) && len(yearCandidates) != 0 {
		eligible = append(eligible, yearCandidates[:min(len(yearCandidates), maxAutomaticTitleQueries)]...)
	}
	if len(documents) == 0 {
		return AutomaticMatch{State: AutoNoMatch, Reason: "title_not_found"}, nil
	}
	numberedTitle := false
	seriesFallback := false
	translatedTitleFallback := false
	alternativeTitleFallback := false
	if input.Year <= 0 {
		ranked = RankCandidates(MatchHint{Kind: input.Kind, Title: title}, documents)
		exact := exactTitleCandidates(ranked, queries)
		if len(exact) == 0 && input.Kind == Movie {
			exact = numberedTitleCandidates(ranked, queries)
			numberedTitle = len(exact) != 0
		}
		if len(exact) == 0 && input.Kind == Movie && searchComplete && input.DurationMs > 0 && len(ranked) != 0 {
			exact = append(exact, ranked[:min(len(ranked), maxAutomaticTitleQueries)]...)
			translatedTitleFallback = len(exact) != 0
			fetchParts = append(fetchParts, AlternativeTitles)
		}
		if len(exact) == 0 && input.Kind == Series && searchComplete {
			exact = append(exact, ranked[:min(len(ranked), maxAutomaticTitleQueries)]...)
			seriesFallback = len(exact) != 0
		}
		if len(exact) == 0 || !searchComplete || input.Kind == Movie && input.DurationMs <= 0 {
			return review("year_required")
		}
		eligible = append(eligible, exact...)
	}
	if len(eligible) == 0 {
		exact := exactTitleCandidates(ranked, queries)
		if len(exact) == 0 && input.Kind == Movie {
			exact = numberedTitleCandidates(ranked, queries)
			numberedTitle = len(exact) != 0
		}
		if len(exact) == 0 && input.Year > 0 && input.Kind == Movie && input.DurationMs > 0 && searchComplete && len(ranked) != 0 {
			exact = append(exact, ranked[:min(len(ranked), maxAutomaticTitleQueries)]...)
			alternativeTitleFallback = true
			fetchParts = append(fetchParts, AlternativeTitles)
		}
		if len(exact) == 0 {
			return review("title_year_conflict")
		}
		if len(exact) > 1 {
			if input.DurationMs <= 0 {
				return review("ambiguous_candidates")
			}
		} else if len(exact) == 0 {
			return review("title_year_conflict")
		}
		// Search result dates can be stale. Exact-title candidates may be
		// fetched, but the detail's own release year remains a hard fence below.
		eligible = append(eligible, exact...)
	}
	if len(eligible) > 1 {
		deduped := make([]MatchCandidate, 0, len(eligible))
		seenEligible := make(map[EntityRef]struct{}, len(eligible))
		for _, item := range eligible {
			if _, exists := seenEligible[item.Entity]; !exists {
				seenEligible[item.Entity] = struct{}{}
				deduped = append(deduped, item)
			}
		}
		eligible = deduped
	}
	var document Document
	var projection TMDBProjection
	var candidate MatchCandidate
	runtimeDisambiguated := false
	var closestRuntimeDifference int64
	if len(eligible) > 1 {
		if input.DurationMs <= 0 && len(input.Parts) == 0 && input.Kind != Series {
			return review("ambiguous_candidates")
		}
		type compatibleCandidate struct {
			candidate  MatchCandidate
			document   Document
			projection TMDBProjection
			difference int64
		}
		var compatible []compatibleCandidate
		for _, candidate := range eligible {
			if err := authorize(ctx); err != nil {
				return AutomaticMatch{}, err
			}
			detail, err := client.Fetch(ctx, candidate.Entity, FetchOptions{Language: language, Parts: fetchParts})
			if err != nil {
				if providerErrorIs(err, NotFound) {
					continue
				}
				return AutomaticMatch{}, err
			}
			projected, err := ProjectTMDB(detail)
			if err != nil {
				return AutomaticMatch{}, err
			}
			direct, alternative := documentMatchesAnyQuery(detail, queries)
			if !direct && !alternative {
				continue
			}
			if year := projected.Item.Fields["year"]; input.Year > 0 && len(year) != 0 && year[0] != strconv.Itoa(input.Year) {
				providerYear, _ := strconv.Atoi(year[0])
				if input.Kind != Series || input.SeasonNumber == nil || *input.SeasonNumber <= 1 || providerYear == 0 || providerYear >= input.Year {
					continue
				}
				if !client.seasonAirYearMatches(ctx, detail.Entity, *input.SeasonNumber, input.Year, language, authorize) {
					continue
				}
			}
			var difference int64
			if len(input.Parts) == 0 && input.Kind == Movie {
				runtime := documentRuntimeMinutes(detail)
				if runtime == 0 {
					continue
				}
				difference = runtimeDifferenceMs(input.DurationMs, runtime)
			}
			compatible = append(compatible, compatibleCandidate{candidate: candidate, document: detail, projection: projected,
				difference: difference})
		}
		if input.Kind == Series || len(input.Parts) > 0 {
			if len(compatible) > 1 {
				return review("ambiguous_candidates")
			}
		} else if len(compatible) > 1 {
			best := compatible[0]
			tied := false
			for _, candidate := range compatible[1:] {
				switch {
				case candidate.difference < best.difference:
					best, tied = candidate, false
				case candidate.difference == best.difference:
					tied = true
				}
			}
			if tied {
				return review("ambiguous_candidates")
			}
			compatible = []compatibleCandidate{best}
		}
		if len(compatible) == 0 {
			if input.Kind == Series {
				if input.Year > 0 {
					return review("title_year_conflict")
				}
				return review("year_required")
			}
			if len(input.Parts) > 0 {
				return review("title_year_conflict")
			}
			return review("runtime_unknown")
		}
		candidate = compatible[0].candidate
		document, projection = compatible[0].document, compatible[0].projection
		runtimeDisambiguated = input.Kind == Movie && len(input.Parts) == 0
		closestRuntimeDifference = compatible[0].difference
	} else {
		if len(eligible) != 1 {
			return review("ambiguous_candidates")
		}
		candidate = eligible[0]
		if err := authorize(ctx); err != nil {
			return AutomaticMatch{}, err
		}
		var err error
		document, err = client.Fetch(ctx, candidate.Entity, FetchOptions{Language: language, Parts: fetchParts})
		if err != nil {
			if providerErrorIs(err, NotFound) {
				return AutomaticMatch{State: AutoNoMatch, Reason: "identifier_not_found"}, nil
			}
			return AutomaticMatch{}, err
		}
		projection, err = ProjectTMDB(document)
		if err != nil {
			return AutomaticMatch{}, err
		}
	}
	titleField, originalField := "title", "original_title"
	if input.Kind == Series {
		titleField, originalField = "name", "original_name"
	}
	matchedQuery := ""
	matchedAlternative := false
	for _, query := range queries {
		direct, alternative := documentQueryTitleMatch(query, document)
		matches := direct || alternative
		if !matches && (numberedTitle || input.Kind == Movie) {
			if numberedTitleMatches(query, textField(document, titleField)) || numberedTitleMatches(query, textField(document, originalField)) {
				matches = true
				numberedTitle = true
			}
		}
		if matches {
			matchedQuery = query
			matchedAlternative = alternative && !direct
			break
		}
	}
	if matchedQuery == "" {
		if input.Year <= 0 && input.Kind == Series && seriesFallback {
			return review("year_required")
		}
		if input.Year <= 0 && translatedTitleFallback {
			return review("year_required")
		}
		if alternativeTitleFallback {
			return review("title_year_conflict")
		}
		if input.Year <= 0 {
			return review("title_conflict")
		}
		return review("title_year_conflict")
	}
	yearDifferenceVerified := false
	seasonYearVerified := false
	if input.Year > 0 && len(projection.Item.Fields["year"]) != 0 && projection.Item.Fields["year"][0] != strconv.Itoa(input.Year) {
		providerYear, _ := strconv.Atoi(projection.Item.Fields["year"][0])
		if input.Kind == Series && input.SeasonNumber != nil && *input.SeasonNumber > 1 && providerYear > 0 && input.Year > providerYear {
			if client.seasonAirYearMatches(ctx, document.Entity, *input.SeasonNumber, input.Year, language, authorize) {
				seasonYearVerified = true
			} else {
				return review("title_year_conflict")
			}
		} else {
			yearDifference := providerYear - input.Year
			if yearDifference < 0 {
				yearDifference = -yearDifference
			}
			runtime := documentRuntimeMinutes(document)
			if providerYear == 0 || yearDifference != 1 || len(input.Parts) > 0 || input.DurationMs <= 0 || runtime == 0 || !runtimeMatches(input.DurationMs, runtime) {
				return review("title_year_conflict")
			}
			yearDifferenceVerified = true
		}
	}
	evidence := append([]string(nil), candidate.Evidence...)
	if seasonYearVerified {
		evidence = append(evidence, "season_year_match")
	}
	if translatedTitleFallback {
		evidence = append(evidence, "translated_title_without_year")
	}
	if adultFallback {
		evidence = append(evidence, "adult_search_fallback")
	}
	if yearDifferenceVerified {
		if !slices.Contains(evidence, "year_difference") {
			evidence = append(evidence, "year_difference")
		}
		evidence = append(evidence, "year_difference_runtime_verified")
	}
	if input.Year <= 0 && input.Kind != Series && !runtimeDisambiguated {
		runtime := documentRuntimeMinutes(document)
		if runtime == 0 {
			return review("runtime_unknown")
		}
		if runtimeMatches(input.DurationMs, runtime) {
			evidence = append(evidence, "runtime_match")
		} else {
			evidence = append(evidence, "runtime_difference")
		}
	}
	if runtimeDisambiguated {
		evidence = append(evidence, "runtime_disambiguation", "closest_runtime")
		if closestRuntimeDifference <= int64(runtimeToleranceMinutes(documentRuntimeMinutes(document)))*60_000 {
			evidence = append(evidence, "runtime_match")
		} else {
			evidence = append(evidence, "runtime_difference")
		}
	}
	if input.Year <= 0 {
		if seriesFallback {
			evidence = append(evidence, "series_title_verified")
		} else if numberedTitle {
			evidence = append(evidence, "numbered_title_without_year")
		} else {
			evidence = append(evidence, "exact_title_without_year")
		}
	} else if numberedTitle {
		evidence = append(evidence, "numbered_title_match")
	}
	if unfilteredSearch {
		evidence = append(evidence, "unfiltered_title_search")
	}
	if !slices.Contains(evidence, "title_match") {
		if matchedAlternative {
			evidence = append(evidence, "alternative_title_match")
		} else if matchedQuery == title {
			evidence = append(evidence, "title_match")
		} else {
			evidence = append(evidence, "alias_title_match")
		}
	}
	evidence = append(evidence, "unique_candidate")
	return AutomaticMatch{State: AutoMatched, Evidence: evidence, Document: document, Projection: projection}, nil
}

func candidateFromDocument(document Document, projection TMDBProjection, evidence []string) MatchCandidate {
	titleField, originalField := "title", "original_title"
	if document.Entity.Kind == Series {
		titleField, originalField = "name", "original_name"
	}
	year := 0
	if values := projection.Item.Fields["year"]; len(values) != 0 {
		year, _ = strconv.Atoi(values[0])
	}
	return MatchCandidate{Entity: document.Entity, Title: firstMatchField(projection.Item.Fields, titleField),
		OriginalTitle: firstMatchField(projection.Item.Fields, originalField), Year: year, Evidence: append([]string(nil), evidence...)}
}

func firstMatchField(fields map[string][]string, name string) string {
	values := fields[name]
	if len(values) == 0 {
		return ""
	}
	return strings.TrimSpace(values[0])
}

func documentMatchesAnyQuery(document Document, queries []string) (bool, bool) {
	direct, alternative := false, false
	for _, query := range queries {
		queryDirect, queryAlternative := documentQueryTitleMatch(query, document)
		direct = direct || queryDirect
		alternative = alternative || queryAlternative
	}
	return direct, alternative
}

func documentQueryTitleMatch(query string, document Document) (bool, bool) {
	titleField, originalField := "title", "original_title"
	if document.Entity.Kind == Series {
		titleField, originalField = "name", "original_name"
	}
	query = matchTitle(query)
	direct := query != "" && (query == matchTitle(textField(document, titleField)) || query == matchTitle(textField(document, originalField)))
	return direct, !direct && alternativeTitleMatches(document, query)
}

func alternativeTitleMatches(document Document, query string) bool {
	if query == "" {
		return false
	}
	var payload struct {
		Titles []struct {
			Title string `json:"title"`
		} `json:"titles"`
		Results []struct {
			Title string `json:"title"`
		} `json:"results"`
	}
	if json.Unmarshal(document.Fields["alternative_titles"], &payload) != nil {
		return false
	}
	titles := payload.Titles
	if len(titles) == 0 {
		titles = payload.Results
	}
	if len(titles) > 1000 {
		return false
	}
	for _, title := range titles {
		if matchTitle(title.Title) == query {
			return true
		}
	}
	return false
}

func alternativeTitleSearchTitle(title string) bool {
	if containsCJK(title) {
		return true
	}
	return len(strings.Fields(title)) >= 2 && romanizedTitle(title)
}

func containsCJK(value string) bool {
	for _, r := range value {
		if unicode.Is(unicode.Han, r) || unicode.Is(unicode.Hiragana, r) || unicode.Is(unicode.Katakana, r) || unicode.Is(unicode.Hangul, r) {
			return true
		}
	}
	return false
}

func (client *TMDBClient) seasonAirYearMatches(ctx context.Context, series EntityRef, seasonNumber, expectedYear int,
	language string, authorize func(context.Context) error) bool {
	if err := authorize(ctx); err != nil {
		return false
	}
	seasonDoc, err := client.FetchSeason(ctx, series, seasonNumber, FetchOptions{Language: language})
	if err != nil {
		return false
	}
	season, err := ProjectTMDBSeasonMetadata(seasonDoc)
	if err != nil || len(season.AirDate) < 4 {
		return false
	}
	airYear, err := strconv.Atoi(season.AirDate[:4])
	return err == nil && airYear == expectedYear
}

// buildAutomaticMatchQueries constructs normalized query variants (cleaned CJK/release tags
// and split bilingual CJK/Latin segments) capped at maxAutomaticTitleQueries.
func buildAutomaticMatchQueries(title string, aliases []string) []string {
	queries := make([]string, 0, maxAutomaticTitleQueries)
	add := func(candidate string) {
		candidate = strings.TrimSpace(candidate)
		if candidate == "" || len(queries) >= maxAutomaticTitleQueries || slices.Contains(queries, candidate) {
			return
		}
		queries = append(queries, candidate)
	}
	add(title)
	if cleaned := cleanCJKTitleNoise(title); cleaned != "" && cleaned != title {
		add(cleaned)
	}
	for _, alias := range aliases {
		add(alias)
		if cleaned := cleanCJKTitleNoise(alias); cleaned != "" && cleaned != alias {
			add(cleaned)
		}
	}
	// Split bilingual titles like "花魁 Sakuran" or "洛基 Loki" into CJK and Latin halves.
	for _, seed := range append([]string(nil), queries...) {
		if cjkPart, latinPart := splitBilingualTitle(seed); cjkPart != "" && latinPart != "" {
			add(cjkPart)
			add(latinPart)
		}
	}
	return queries
}

func cleanCJKTitleNoise(value string) string {
	s := strings.TrimSpace(value)
	if s == "" {
		return ""
	}
	// Strip bracketed release tags such as 【4K蓝光】 / [中字] / （未删减版）
	brackets := [][2]string{{"【", "】"}, {"[", "]"}, {"（", "）"}, {"(", ")"}}
	for _, pair := range brackets {
		for {
			start := strings.Index(s, pair[0])
			if start < 0 {
				break
			}
			end := strings.Index(s[start+len(pair[0]):], pair[1])
			if end < 0 {
				break
			}
			inner := s[start+len(pair[0]) : start+len(pair[0])+end]
			if !isReleaseNoiseTag(inner) {
				break
			}
			s = strings.TrimSpace(s[:start] + " " + s[start+len(pair[0])+end+len(pair[1]):])
		}
	}
	return strings.Join(strings.Fields(s), " ")
}

func isReleaseNoiseTag(tag string) bool {
	lower := strings.ToLower(strings.TrimSpace(tag))
	if lower == "" {
		return true
	}
	noiseTokens := []string{
		"4k", "2160p", "1080p", "720p", "hdr", "dv", "remux", "bluray", "bdrip", "web-dl", "webdl",
		"蓝光", "高码", "未删减", "删减", "导演剪辑", "加长版", "重制版", "修复版", "中字", "中英", "双语", "国粤", "国语", "粤语", "特效字幕",
	}
	for _, token := range noiseTokens {
		if strings.Contains(lower, token) {
			return true
		}
	}
	return false
}

func splitBilingualTitle(value string) (string, string) {
	fields := strings.Fields(strings.TrimSpace(value))
	if len(fields) < 2 {
		return "", ""
	}
	var cjk, latin []string
	var lastCJK bool
	var leadingNumbers []string
	for _, field := range fields {
		if containsCJK(field) {
			cjk = append(cjk, leadingNumbers...)
			leadingNumbers = nil
			cjk = append(cjk, field)
			lastCJK = true
		} else if latinTitleToken(field) {
			latin = append(latin, leadingNumbers...)
			leadingNumbers = nil
			normalized := strings.ReplaceAll(field, "：", ": ")
			latin = append(latin, strings.TrimSpace(normalized))
			lastCJK = false
		} else if strings.IndexFunc(field, func(r rune) bool { return !unicode.IsDigit(r) }) == -1 {
			// A separated sequel number belongs to its title. Dropping it
			// can turn both search aliases into an exact match for part one.
			switch {
			case lastCJK:
				cjk = append(cjk, field)
			case len(latin) > 0:
				latin = append(latin, field)
			default:
				leadingNumbers = append(leadingNumbers, field)
			}
		}
	}
	if len(cjk) == 0 || len(latin) == 0 {
		return "", ""
	}
	return strings.Join(cjk, " "), strings.Join(strings.Fields(strings.Join(latin, " ")), " ")
}

func latinTitleToken(token string) bool {
	token = strings.TrimSpace(token)
	if token == "" {
		return false
	}
	hasLetter := false
	for _, r := range token {
		if unicode.Is(unicode.Han, r) {
			return false
		}
		if unicode.IsLetter(r) {
			hasLetter = true
			continue
		}
		if unicode.IsDigit(r) || unicode.IsSpace(r) || r == '-' || r == '\'' || r == '’' || r == ':' || r == '：' || r == '&' || r == '!' || r == '?' || r == '.' {
			continue
		}
		return false
	}
	return hasLetter
}

func romanizedTitle(title string) bool {
	title = strings.TrimSpace(title)
	if title == "" {
		return false
	}
	for _, r := range title {
		if unicode.Is(unicode.Han, r) || unicode.IsDigit(r) {
			return false
		}
		if !unicode.IsSpace(r) && !unicode.IsLetter(r) && r != '-' && r != '\'' && r != '’' {
			return false
		}
		if unicode.IsLetter(r) && r > unicode.MaxASCII {
			return false
		}
	}
	return true
}

func numberedTitleCandidates(candidates []MatchCandidate, queries []string) []MatchCandidate {
	result := make([]MatchCandidate, 0, 1)
	seen := make(map[EntityRef]struct{}, len(candidates))
	for _, candidate := range candidates {
		matched := false
		for _, query := range queries {
			matched = matched || numberedTitleMatches(query, candidate.Title) || numberedTitleMatches(query, candidate.OriginalTitle)
		}
		if !matched {
			continue
		}
		if _, exists := seen[candidate.Entity]; exists {
			continue
		}
		seen[candidate.Entity] = struct{}{}
		result = append(result, candidate)
	}
	return result
}

func numberedTitleMatches(query, candidate string) bool {
	query = strings.TrimSpace(query)
	candidate = strings.TrimSpace(candidate)
	queryRunes := []rune(query)
	if len(queryRunes) < 2 || !unicode.IsDigit(queryRunes[len(queryRunes)-1]) || !strings.HasPrefix(candidate, query) {
		return false
	}
	remainder := []rune(strings.TrimPrefix(candidate, query))
	if len(remainder) == 0 {
		return false
	}
	switch remainder[0] {
	case ':', '：', '-', '—':
		return true
	default:
		return unicode.IsSpace(remainder[0])
	}
}

func matchesAnyTitle(candidate MatchCandidate, queries []string) bool {
	for _, query := range queries {
		if matchTitle(query) == matchTitle(candidate.Title) || matchTitle(query) == matchTitle(candidate.OriginalTitle) {
			return true
		}
	}
	return false
}

func exactTitleCandidates(candidates []MatchCandidate, queries []string) []MatchCandidate {
	result := make([]MatchCandidate, 0, 1)
	seen := make(map[EntityRef]struct{}, len(candidates))
	for _, candidate := range candidates {
		if !matchesAnyTitle(candidate, queries) {
			continue
		}
		if _, exists := seen[candidate.Entity]; exists {
			continue
		}
		seen[candidate.Entity] = struct{}{}
		result = append(result, candidate)
	}
	return result
}

func providerErrorIs(err error, code ErrorCode) bool {
	var providerError *Error
	return errors.As(err, &providerError) && providerError.Code == code
}
