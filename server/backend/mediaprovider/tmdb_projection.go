package mediaprovider

import (
	"encoding/json"
	"strconv"
	"strings"
	"time"
	"unicode"

	"github.com/Kkwans/nas-file-browser/backend/mediametadata"
)

// TMDBProjection is descriptive provider evidence. Image paths are not URLs
// or Fileway assets; the artwork importer must still authorize and fetch them.
type TMDBProjection struct {
	Item         mediametadata.Item
	PosterPath   string
	BackdropPath string
	LogoPath     string
	LogoChecked  bool
}

type tmdbProjectionPerson struct {
	ID          *int64 `json:"id"`
	Name        string `json:"name"`
	ProfilePath string `json:"profile_path"`
	Character   string `json:"character"`
	Order       *int   `json:"order"`
	Department  string `json:"department"`
	Job         string `json:"job"`
	Roles       []struct {
		Character string `json:"character"`
	} `json:"roles"`
	Jobs []struct {
		Job string `json:"job"`
	} `json:"jobs"`
}

type tmdbProjectionCredits struct {
	Cast []tmdbProjectionPerson `json:"cast"`
	Crew []tmdbProjectionPerson `json:"crew"`
}

type tmdbProjectionFields struct {
	ID            *int64 `json:"id"`
	Title         string `json:"title"`
	OriginalTitle string `json:"original_title"`
	Name          string `json:"name"`
	OriginalName  string `json:"original_name"`
	Overview      string `json:"overview"`
	ReleaseDate   string `json:"release_date"`
	FirstAirDate  string `json:"first_air_date"`
	Genres        []struct {
		Name string `json:"name"`
	} `json:"genres"`
	Runtime             *int     `json:"runtime"`
	EpisodeRunTime      []int    `json:"episode_run_time"`
	OriginCountry       []string `json:"origin_country"`
	ProductionCountries []struct {
		ISO31661 string `json:"iso_3166_1"`
		Name     string `json:"name"`
	} `json:"production_countries"`
	IMDbID      string `json:"imdb_id"`
	ExternalIDs *struct {
		IMDbID string `json:"imdb_id"`
	} `json:"external_ids"`
	VoteAverage         *float64               `json:"vote_average"`
	VoteCount           *int64                 `json:"vote_count"`
	PosterPath          string                 `json:"poster_path"`
	BackdropPath        string                 `json:"backdrop_path"`
	Credits             *tmdbProjectionCredits `json:"credits"`
	AggregateCredits    *tmdbProjectionCredits `json:"aggregate_credits"`
	BelongsToCollection *struct {
		ID           int64  `json:"id"`
		Name         string `json:"name"`
		PosterPath   string `json:"poster_path"`
		BackdropPath string `json:"backdrop_path"`
	} `json:"belongs_to_collection"`
}

// ProjectTMDB converts a fetched movie or series document into the existing
// metadata evidence shape. It neither selects a match nor applies field
// priority, user state, or an artwork import. Empty fields are not clears.
func ProjectTMDB(document Document) (TMDBProjection, error) {
	var result TMDBProjection
	if document.Entity.Provider != "tmdb" || document.Entity.ID <= 0 || (document.Entity.Kind != Movie && document.Entity.Kind != Series) {
		return result, &Error{Code: InvalidRequest}
	}
	encoded, err := json.Marshal(document.Fields)
	if err != nil {
		return result, &Error{Code: InvalidResponse}
	}
	var source tmdbProjectionFields
	if err := json.Unmarshal(encoded, &source); err != nil || source.ID == nil || *source.ID != document.Entity.ID {
		return result, &Error{Code: InvalidResponse}
	}
	result.Item = mediametadata.Item{Kind: mediametadata.Movie, Fields: make(map[string][]string)}
	title, original, date := source.Title, source.OriginalTitle, source.ReleaseDate
	credits := source.Credits
	if document.Entity.Kind == Series {
		result.Item.Kind = mediametadata.TVShow
		title, original, date = source.Name, source.OriginalName, source.FirstAirDate
		if source.AggregateCredits != nil {
			credits = source.AggregateCredits
		}
	}
	title = chineseTitle(document, title)
	addTMDBField(result.Item.Fields, "title", title)
	addTMDBField(result.Item.Fields, "originaltitle", original)
	addTMDBField(result.Item.Fields, "plot", source.Overview)
	if parsed, err := time.Parse(time.DateOnly, strings.TrimSpace(date)); err == nil && parsed.Year() > 0 {
		addTMDBField(result.Item.Fields, "year", strconv.Itoa(parsed.Year()))
		addTMDBField(result.Item.Fields, "premiered", parsed.Format(time.DateOnly))
	}
	for _, genre := range source.Genres {
		for _, piece := range splitTMDBCompoundGenre(genre.Name) {
			addTMDBField(result.Item.Fields, "genre", piece)
		}
	}
	if source.Runtime != nil && *source.Runtime > 0 && *source.Runtime <= 24*60 {
		addTMDBField(result.Item.Fields, "runtime", strconv.Itoa(*source.Runtime))
	} else if len(source.EpisodeRunTime) > 0 && source.EpisodeRunTime[0] > 0 && source.EpisodeRunTime[0] <= 24*60 {
		addTMDBField(result.Item.Fields, "runtime", strconv.Itoa(source.EpisodeRunTime[0]))
	}
	seenCountries := make(map[string]struct{}, 4)
	for _, pc := range source.ProductionCountries {
		code := strings.ToUpper(strings.TrimSpace(pc.ISO31661))
		if code == "" {
			code = strings.TrimSpace(pc.Name)
		}
		if code != "" {
			if _, ok := seenCountries[code]; !ok {
				seenCountries[code] = struct{}{}
				addTMDBField(result.Item.Fields, "country", code)
			}
		}
	}
	for _, oc := range source.OriginCountry {
		code := strings.ToUpper(strings.TrimSpace(oc))
		if code != "" {
			if _, ok := seenCountries[code]; !ok {
				seenCountries[code] = struct{}{}
				addTMDBField(result.Item.Fields, "country", code)
			}
		}
	}
	result.Item.ExternalIDs = append(result.Item.ExternalIDs, mediametadata.ExternalID{Provider: "tmdb", Value: strconv.FormatInt(document.Entity.ID, 10), Tag: "tmdbid"})
	imdb := strings.TrimSpace(source.IMDbID)
	if source.ExternalIDs != nil {
		other := strings.TrimSpace(source.ExternalIDs.IMDbID)
		if imdb != "" && other != "" && imdb != other {
			return TMDBProjection{}, &Error{Code: InvalidResponse}
		}
		if imdb == "" {
			imdb = other
		}
	}
	if imdb != "" {
		if !validTMDBIMDbWorkID(imdb) {
			return TMDBProjection{}, &Error{Code: InvalidResponse}
		}
		result.Item.ExternalIDs = append(result.Item.ExternalIDs, mediametadata.ExternalID{Provider: "imdb", Value: imdb, Tag: "imdb_id"})
	}
	if source.VoteAverage != nil || source.VoteCount != nil {
		if source.VoteAverage != nil && (*source.VoteAverage < 0 || *source.VoteAverage > 10) || source.VoteCount != nil && *source.VoteCount < 0 {
			return TMDBProjection{}, &Error{Code: InvalidResponse}
		}
		scale := float64(10)
		rating := mediametadata.Rating{RawSource: "tmdb", Provider: "tmdb", Metric: mediametadata.UserAverage, Scale: &scale, CountKind: "user_votes", Value: source.VoteAverage, Count: source.VoteCount, Fields: map[string][]string{}}
		if source.VoteAverage != nil {
			rating.Fields["value"] = []string{string(document.Fields["vote_average"])}
		}
		if source.VoteCount != nil {
			rating.Fields["votes"] = []string{string(document.Fields["vote_count"])}
			rating.CountPrecision = "exact"
		}
		result.Item.Ratings = []mediametadata.Rating{rating}
	}
	if credits != nil {
		result.Item.Credits = projectTMDBCredits(*credits)
	}
	if source.BelongsToCollection != nil {
		collection := source.BelongsToCollection
		if collection.ID <= 0 || strings.TrimSpace(collection.Name) == "" {
			return TMDBProjection{}, &Error{Code: InvalidResponse}
		}
		result.Item.Collections = append(result.Item.Collections, mediametadata.CollectionDeclaration{
			Tag:    "set",
			Fields: map[string][]string{"name": {strings.TrimSpace(collection.Name)}},
			ExternalIDs: []mediametadata.ExternalID{{
				Provider: "tmdb", Value: strconv.FormatInt(collection.ID, 10), Tag: "collection_id",
			}},
		})
	}
	// Reuse the importer's existing path validation, without retaining its URL.
	for _, image := range []struct {
		kind ArtworkKind
		path string
		out  *string
	}{{Poster, source.PosterPath, &result.PosterPath}, {Backdrop, source.BackdropPath, &result.BackdropPath}} {
		if image.path != "" {
			if _, err := CatalogArtworkURL(image.kind, image.path); err != nil {
				return TMDBProjection{}, &Error{Code: InvalidResponse}
			}
			*image.out = image.path
		}
	}
	result.LogoPath, result.LogoChecked = SelectTMDBLogo(document.Fields["images"], document.Entity.ID)
	return result, nil
}

type TMDBSeasonMetadata struct {
	ID           int64
	SeasonNumber int
	Title        string
	Overview     string
	AirDate      string
	PosterPath   string
}

func ProjectTMDBSeasonMetadata(document Document) (TMDBSeasonMetadata, error) {
	if document.Entity.Provider != "tmdb" || document.Entity.Kind != Season {
		return TMDBSeasonMetadata{}, &Error{Code: InvalidRequest}
	}
	encoded, err := json.Marshal(document.Fields)
	if err != nil {
		return TMDBSeasonMetadata{}, &Error{Code: InvalidResponse}
	}
	var source struct {
		ID           *int64 `json:"id"`
		SeasonNumber *int   `json:"season_number"`
		Name         string `json:"name"`
		Overview     string `json:"overview"`
		AirDate      string `json:"air_date"`
		PosterPath   string `json:"poster_path"`
	}
	if err := json.Unmarshal(encoded, &source); err != nil || source.ID == nil || *source.ID <= 0 || *source.ID != document.Entity.ID ||
		source.SeasonNumber == nil || *source.SeasonNumber < 0 || *source.SeasonNumber > 999 {
		return TMDBSeasonMetadata{}, &Error{Code: InvalidResponse}
	}
	airDate := strings.TrimSpace(source.AirDate)
	if airDate != "" {
		if _, err := time.Parse(time.DateOnly, airDate); err != nil {
			return TMDBSeasonMetadata{}, &Error{Code: InvalidResponse}
		}
	}
	if source.PosterPath != "" {
		if _, err := tmdbImageURL(tmdbImageBase, "w300", source.PosterPath); err != nil {
			return TMDBSeasonMetadata{}, &Error{Code: InvalidResponse}
		}
	}
	return TMDBSeasonMetadata{ID: *source.ID, SeasonNumber: *source.SeasonNumber, Title: strings.TrimSpace(source.Name),
		Overview: strings.TrimSpace(source.Overview), AirDate: airDate, PosterPath: source.PosterPath}, nil
}

type TMDBEpisodeMetadata struct {
	ID             int64
	SeasonNumber   int
	Number         int
	Title          string
	OriginalTitle  string
	Overview       string
	AirDate        string
	RuntimeMinutes int
	StillPath      string
}

func ProjectTMDBSeasonEpisodes(document Document) ([]TMDBEpisodeMetadata, error) {
	if document.Entity.Provider != "tmdb" || document.Entity.Kind != Season {
		return nil, &Error{Code: InvalidRequest}
	}
	encoded, err := json.Marshal(document.Fields)
	if err != nil {
		return nil, &Error{Code: InvalidResponse}
	}
	var source struct {
		ID           *int64 `json:"id"`
		SeasonNumber *int   `json:"season_number"`
		Episodes     []struct {
			ID            *int64 `json:"id"`
			EpisodeNumber int    `json:"episode_number"`
			Name          string `json:"name"`
			OriginalName  string `json:"original_name"`
			Overview      string `json:"overview"`
			AirDate       string `json:"air_date"`
			Runtime       int    `json:"runtime"`
			StillPath     string `json:"still_path"`
		} `json:"episodes"`
	}
	if err := json.Unmarshal(encoded, &source); err != nil || source.ID == nil || *source.ID <= 0 || *source.ID != document.Entity.ID ||
		source.SeasonNumber == nil || *source.SeasonNumber < 0 || len(source.Episodes) > 1000 {
		return nil, &Error{Code: InvalidResponse}
	}
	result := make([]TMDBEpisodeMetadata, 0, len(source.Episodes))
	ids := make(map[int64]struct{}, len(source.Episodes))
	numbers := make(map[int]struct{}, len(source.Episodes))
	for _, episode := range source.Episodes {
		if episode.ID == nil || *episode.ID <= 0 || episode.EpisodeNumber < 0 || episode.EpisodeNumber > 9999 || episode.Runtime < 0 || episode.Runtime > 24*60 {
			return nil, &Error{Code: InvalidResponse}
		}
		if _, duplicate := ids[*episode.ID]; duplicate {
			return nil, &Error{Code: InvalidResponse}
		}
		if _, duplicate := numbers[episode.EpisodeNumber]; duplicate {
			return nil, &Error{Code: InvalidResponse}
		}
		ids[*episode.ID], numbers[episode.EpisodeNumber] = struct{}{}, struct{}{}
		airDate := strings.TrimSpace(episode.AirDate)
		if airDate != "" {
			if _, err := time.Parse(time.DateOnly, airDate); err != nil {
				return nil, &Error{Code: InvalidResponse}
			}
		}
		if episode.StillPath != "" {
			if _, err := tmdbImageURL(tmdbImageBase, "w300", episode.StillPath); err != nil {
				return nil, &Error{Code: InvalidResponse}
			}
		}
		result = append(result, TMDBEpisodeMetadata{
			ID: *episode.ID, SeasonNumber: *source.SeasonNumber, Number: episode.EpisodeNumber, Title: strings.TrimSpace(episode.Name),
			OriginalTitle: strings.TrimSpace(episode.OriginalName), Overview: strings.TrimSpace(episode.Overview), AirDate: airDate,
			RuntimeMinutes: episode.Runtime, StillPath: episode.StillPath,
		})
	}
	return result, nil
}

func chineseTitle(document Document, title string) string {
	if !strings.HasPrefix(strings.ToLower(document.Language), "zh") || containsHan(title) {
		return title
	}
	var payload struct {
		Titles []struct {
			Title    string `json:"title"`
			ISO      string `json:"iso_3166_1"`
			Language string `json:"language"`
		} `json:"titles"`
		Results []struct {
			Title    string `json:"title"`
			ISO      string `json:"iso_3166_1"`
			Language string `json:"language"`
		} `json:"results"`
	}
	if json.Unmarshal(document.Fields["alternative_titles"], &payload) != nil {
		return title
	}
	alternatives := payload.Titles
	if len(alternatives) == 0 {
		alternatives = payload.Results
	}
	chinese, simplified := "", ""
	for _, alternative := range alternatives {
		if !containsHan(alternative.Title) {
			continue
		}
		if chinese == "" {
			chinese = alternative.Title
		}
		if alternative.ISO == "CN" {
			simplified = alternative.Title
			break
		}
	}
	if simplified != "" {
		return simplified
	}
	if chinese != "" {
		return chinese
	}
	return title
}

func containsHan(value string) bool {
	for _, r := range value {
		if unicode.Is(unicode.Han, r) {
			return true
		}
	}
	return false
}

func splitTMDBCompoundGenre(raw string) []string {
	trimmed := strings.TrimSpace(raw)
	switch strings.ToLower(trimmed) {
	case "sci-fi & fantasy", "科幻奇幻", "科幻与奇幻":
		return []string{"科幻", "奇幻"}
	case "action & adventure", "动作冒险", "动作与冒险":
		return []string{"动作", "冒险"}
	case "war & politics", "战争政治", "战争与政治":
		return []string{"战争", "政治"}
	default:
		if trimmed == "" {
			return nil
		}
		return []string{trimmed}
	}
}

func addTMDBField(fields map[string][]string, name, value string) {
	if value = strings.TrimSpace(value); value != "" {
		fields[name] = append(fields[name], value)
	}
}

func validTMDBIMDbWorkID(value string) bool {
	if len(value) < 3 || len(value) > 128 || !strings.HasPrefix(value, "tt") {
		return false
	}
	return strings.IndexFunc(value[2:], func(r rune) bool { return r < '0' || r > '9' }) == -1
}

func projectTMDBCredits(credits tmdbProjectionCredits) []mediametadata.Credit {
	var result []mediametadata.Credit
	for _, cast := range credits.Cast {
		credit, ok := tmdbPersonCredit(cast, "actor")
		if !ok {
			continue
		}
		addTMDBField(credit.Fields, "role", cast.Character)
		for _, role := range cast.Roles {
			addTMDBField(credit.Fields, "role", role.Character)
		}
		if cast.Order != nil && *cast.Order >= 0 {
			addTMDBField(credit.Fields, "order", strconv.Itoa(*cast.Order))
		}
		result = append(result, credit)
	}
	for _, crew := range credits.Crew {
		jobs := []string{}
		if strings.TrimSpace(crew.Job) != "" {
			jobs = append(jobs, crew.Job)
		}
		for _, job := range crew.Jobs {
			if strings.TrimSpace(job.Job) != "" {
				jobs = append(jobs, job.Job)
			}
		}
		if len(jobs) == 0 {
			jobs = append(jobs, "")
		}
		byKind := map[string]int{}
		for _, job := range jobs {
			kind := tmdbCrewKind(crew.Department, job)
			index, exists := byKind[kind]
			if !exists {
				credit, ok := tmdbPersonCredit(crew, kind)
				if !ok {
					break
				}
				addTMDBField(credit.Fields, "department", crew.Department)
				index = len(result)
				result = append(result, credit)
				byKind[kind] = index
			}
			addTMDBField(result[index].Fields, "role", job)
		}
	}
	return result
}

func tmdbPersonCredit(person tmdbProjectionPerson, kind string) (mediametadata.Credit, bool) {
	name := strings.TrimSpace(person.Name)
	if name == "" {
		return mediametadata.Credit{}, false
	}
	credit := mediametadata.Credit{Kind: kind, Tag: kind, Fields: map[string][]string{"name": {name}}}
	if path := strings.TrimSpace(person.ProfilePath); path != "" {
		if _, err := CatalogArtworkURL(Profile, path); err == nil {
			credit.Artwork = []mediametadata.ArtworkDeclaration{{Tag: "thumb", Role: "portrait", Reference: path}}
		}
	}
	if person.ID != nil && *person.ID > 0 {
		credit.ExternalIDs = []mediametadata.ExternalID{{Provider: "tmdb", Value: strconv.FormatInt(*person.ID, 10), Tag: "tmdbid"}}
	}
	return credit, true
}

func tmdbCrewKind(department, job string) string {
	switch strings.TrimSpace(job) {
	case "Director", "Co-Director", "Series Director":
		return "director"
	case "Writer", "Screenplay", "Story", "Teleplay", "Novel", "Original Story", "Screenstory":
		return "writer"
	}
	if strings.EqualFold(strings.TrimSpace(department), "Writing") {
		return "writer"
	}
	return "crew"
}
