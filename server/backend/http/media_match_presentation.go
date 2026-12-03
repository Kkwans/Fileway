package fbhttp

import (
	"context"
	"encoding/json"
	"errors"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode"
	"unicode/utf8"

	"github.com/Kkwans/nas-file-browser/backend/mediaprovider"
)

type matchCandidateSeason struct {
	Number int    `json:"number"`
	Title  string `json:"title,omitempty"`
	Year   int    `json:"year,omitempty"`
}

type matchCandidatePresentation struct {
	PosterPath string
	Cast       []string
	Season     *matchCandidateSeason
}

// projectMatchCandidates adds bounded display evidence only; these values do
// not select or confirm a match. Failed optional provider details fall back to
// the search row, while policy/source failures and provider rate/credential
// failures abort the response.
func projectMatchCandidates(ctx context.Context, client *mediaprovider.TMDBClient, documents []mediaprovider.Document,
	ranked []mediaprovider.MatchCandidate, season *int, language string, starts <-chan time.Time,
	check func(context.Context) error) ([]matchCandidatePresentation, error) {
	result := make([]matchCandidatePresentation, len(ranked))
	docs := make(map[mediaprovider.EntityRef]mediaprovider.Document, len(documents))
	for _, doc := range documents {
		docs[doc.Entity] = doc
	}
	for i, candidate := range ranked {
		var poster string
		_ = json.Unmarshal(docs[candidate.Entity].Fields["poster_path"], &poster)
		if _, err := mediaprovider.CatalogArtworkURL(mediaprovider.Poster, poster); err == nil {
			result[i].PosterPath = poster
		}
	}
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	var checks sync.Mutex
	checked := func() error { checks.Lock(); defer checks.Unlock(); return check(ctx) }
	before := func() error {
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-starts:
		}
		return checked()
	}
	fatal := make(chan error, 2)
	fail := func(err error) {
		select {
		case fatal <- err:
		default:
		}
		cancel()
	}
	providerFatal := func(err error) bool {
		var e *mediaprovider.Error
		return errors.As(err, &e) && (e.Code == mediaprovider.RateLimited || e.Code == mediaprovider.Unauthorized || e.Code == mediaprovider.NeedsConfig)
	}
	jobs := make(chan int)
	var workers sync.WaitGroup
	for range 2 {
		workers.Add(1)
		go func() {
			defer workers.Done()
			for index := range jobs {
				if err := before(); err != nil {
					fail(err)
					return
				}
				doc, err := client.Fetch(ctx, ranked[index].Entity, mediaprovider.FetchOptions{Language: language, Parts: []mediaprovider.Part{mediaprovider.Credits}})
				if err != nil && (providerFatal(err) || ctx.Err() != nil) {
					fail(err)
					return
				}
				if err := checked(); err != nil {
					fail(err)
					return
				}
				if err == nil {
					if projection, projectErr := mediaprovider.ProjectTMDB(doc); projectErr == nil {
						for _, credit := range projection.Item.Credits {
							if credit.Kind != "actor" || len(credit.Fields["name"]) == 0 {
								continue
							}
							name := strings.TrimSpace(credit.Fields["name"][0])
							if validCandidateLabel(name) {
								result[index].Cast = append(result[index].Cast, name)
							}
							if len(result[index].Cast) == 3 {
								break
							}
						}
					}
				}
				if season == nil || ranked[index].Entity.Kind != mediaprovider.Series {
					continue
				}
				if err := before(); err != nil {
					fail(err)
					return
				}
				doc, err = client.FetchSeason(ctx, ranked[index].Entity, *season, mediaprovider.FetchOptions{Language: language})
				if err != nil && (providerFatal(err) || ctx.Err() != nil) {
					fail(err)
					return
				}
				if err := checked(); err != nil {
					fail(err)
					return
				}
				if err == nil {
					if details, projectErr := mediaprovider.ProjectTMDBSeasonMetadata(doc); projectErr == nil {
						value := &matchCandidateSeason{Number: details.SeasonNumber}
						if validCandidateLabel(details.Title) {
							value.Title = details.Title
						}
						if len(details.AirDate) >= 4 {
							value.Year, _ = strconv.Atoi(details.AirDate[:4])
						}
						result[index].Season = value
					}
				}
			}
		}()
	}
	for i := 0; i < min(len(ranked), 6); i++ {
		select {
		case jobs <- i:
		case <-ctx.Done():
			break
		}
		if ctx.Err() != nil {
			break
		}
	}
	close(jobs)
	workers.Wait()
	select {
	case err := <-fatal:
		return nil, err
	default:
	}
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	return result, nil
}

func validCandidateLabel(value string) bool {
	return value != "" && len(value) <= 512 && utf8.ValidString(value) && strings.IndexFunc(value, unicode.IsControl) < 0
}
