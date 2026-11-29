package fbhttp

import (
	"bufio"
	"encoding/json"
	"fmt"
	"io"
	"os"
	"strings"
	"sync"

	"github.com/Kkwans/nas-file-browser/backend/mediametadata"
)

type imdbRatingRecord struct {
	IMDb   string  `json:"imdb"`
	Rating float64 `json:"rating"`
	Votes  int64   `json:"votes"`
}

type imdbRatingIndex map[string]imdbRatingRecord

func parseIMDbRatingIndex(reader io.Reader) (imdbRatingIndex, error) {
	index := make(imdbRatingIndex)
	scanner := bufio.NewScanner(reader)
	for scanner.Scan() {
		line := strings.TrimSpace(scanner.Text())
		if line == "" {
			continue
		}
		var record imdbRatingRecord
		if err := json.Unmarshal([]byte(line), &record); err != nil {
			return nil, fmt.Errorf("parse imdb rating: %w", err)
		}
		if record.IMDb == "" || record.Rating <= 0 || record.Rating > 10 || record.Votes < 0 {
			return nil, fmt.Errorf("invalid imdb rating for %q", record.IMDb)
		}
		index[strings.ToLower(record.IMDb)] = record
	}
	if err := scanner.Err(); err != nil {
		return nil, fmt.Errorf("read imdb ratings: %w", err)
	}
	return index, nil
}

func (index imdbRatingIndex) lookup(imdb string) *imdbRatingRecord {
	record, ok := index[strings.ToLower(imdb)]
	if !ok {
		return nil
	}
	return &record
}

var imdbRatingsOnce sync.Once
var imdbRatingsIndex imdbRatingIndex

func catalogIMDbRatings() imdbRatingIndex {
	imdbRatingsOnce.Do(func() {
		path := os.Getenv("FILEWAY_IMDB_RATINGS_FILE")
		if path == "" {
			path = "/config/imdb-ratings.jsonl"
		}
		file, err := os.Open(path)
		if err != nil {
			return
		}
		defer file.Close()
		imdbRatingsIndex, _ = parseIMDbRatingIndex(file)
	})
	return imdbRatingsIndex
}

func catalogIMDbMetadataRating(imdb string) *mediametadata.Rating {
	record := catalogIMDbRatings().lookup(imdb)
	if record == nil {
		return nil
	}
	scale := 10.0
	count := record.Votes
	return &mediametadata.Rating{RawSource: "imdb", Fields: map[string][]string{}, Provider: "imdb", Metric: mediametadata.UserAverage,
		Value: &record.Rating, Scale: &scale, Count: &count, CountKind: "user_ratings"}
}
