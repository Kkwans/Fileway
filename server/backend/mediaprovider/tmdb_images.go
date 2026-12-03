package mediaprovider

import (
	"context"
	"encoding/json"
	"net/url"
	"slices"
	"strings"
)

type ArtworkKind string

const (
	Poster   ArtworkKind = "poster"
	Backdrop ArtworkKind = "backdrop"
	Profile  ArtworkKind = "profile"
	Still    ArtworkKind = "still"
	Logo     ArtworkKind = "logo"
)

const tmdbImageBase = "https://image.tmdb.org/t/p/"

// CatalogArtworkURL uses standard TMDB sizes for supported placements. The
// path always comes from a confirmed provider document.
func CatalogArtworkURL(kind ArtworkKind, filePath string) (string, error) {
	size := "w500"
	switch kind {
	case Poster:
	case Backdrop:
		size = "w780"
	case Profile:
		size = "w185"
	case Logo:
		if !strings.HasSuffix(filePath, ".png") {
			return "", &Error{Code: InvalidRequest}
		}
	default:
		return "", &Error{Code: InvalidRequest}
	}
	return tmdbImageURL(tmdbImageBase, size, filePath)
}

// SelectTMDBLogo selects only a bounded PNG logo from a provider images
// response. Chinese, English and language-neutral assets are distinct
// priorities; within a language prefer provider rating and resolution.
func SelectTMDBLogo(raw json.RawMessage, expectedID int64) (string, bool) {
	var images struct {
		ID    *int64          `json:"id"`
		Logos json.RawMessage `json:"logos"`
	}
	var logos []struct {
		Path     string  `json:"file_path"`
		Language *string `json:"iso_639_1"`
		Width    int     `json:"width"`
		Height   int     `json:"height"`
		Vote     float64 `json:"vote_average"`
	}
	if expectedID < 1 || json.Unmarshal(raw, &images) != nil || images.ID != nil && *images.ID != expectedID ||
		len(images.Logos) == 0 || string(images.Logos) == "null" || json.Unmarshal(images.Logos, &logos) != nil || len(logos) > 512 {
		return "", false
	}
	best, priority, score, area := "", 4, -1.0, int64(0)
	for _, logo := range logos {
		p := 3
		if logo.Language != nil {
			switch strings.ToLower(*logo.Language) {
			case "zh":
				p = 0
			case "en":
				p = 1
			default:
				continue
			}
		} else {
			p = 2
		}
		pixels := int64(logo.Width) * int64(logo.Height)
		if logo.Width < 1 || logo.Height < 1 || logo.Width > 8192 || logo.Height > 8192 || pixels > 16<<20 || logo.Vote < 0 || logo.Vote > 10 {
			continue
		}
		if _, err := CatalogArtworkURL(Logo, logo.Path); err != nil {
			continue
		}
		if p < priority || p == priority && (logo.Vote > score || logo.Vote == score && pixels > area) {
			best, priority, score, area = logo.Path, p, logo.Vote, pixels
		}
	}
	return best, true
}

// FetchLogoPath reads image metadata for one confirmed work; it does not save
// or publish a match. The caller must enforce provider-use and source fences.
func (client *TMDBClient) FetchLogoPath(ctx context.Context, ref EntityRef, language string) (string, error) {
	if ref.Kind != Movie && ref.Kind != Series {
		return "", &Error{Code: InvalidRequest}
	}
	route, err := entityPath(ref)
	if err != nil {
		return "", err
	}
	query, err := languageQuery(language)
	if err != nil {
		return "", err
	}
	query.Set("include_image_language", "zh,en,null")
	var payload json.RawMessage
	if err := client.get(ctx, route+"/images", query, &payload); err != nil {
		return "", err
	}
	var identity struct {
		ID *int64 `json:"id"`
	}
	if json.Unmarshal(payload, &identity) != nil || identity.ID == nil || *identity.ID != ref.ID {
		return "", &Error{Code: InvalidResponse}
	}
	path, valid := SelectTMDBLogo(payload, ref.ID)
	if !valid {
		return "", &Error{Code: InvalidResponse}
	}
	return path, nil
}

// ImageConfiguration is validated provider configuration, not a caller-defined
// proxy destination. API credentials must not be attached to its public URLs.
type ImageConfiguration struct {
	base  string
	sizes map[ArtworkKind][]string
}

func (client *TMDBClient) Configuration(ctx context.Context) (ImageConfiguration, error) {
	var response struct {
		Images struct {
			Base     string   `json:"secure_base_url"`
			Poster   []string `json:"poster_sizes"`
			Backdrop []string `json:"backdrop_sizes"`
			Profile  []string `json:"profile_sizes"`
			Still    []string `json:"still_sizes"`
		} `json:"images"`
	}
	if err := client.get(ctx, "/configuration", nil, &response); err != nil {
		return ImageConfiguration{}, err
	}
	if response.Images.Base != tmdbImageBase {
		return ImageConfiguration{}, &Error{Code: InvalidResponse}
	}
	sizes := map[ArtworkKind][]string{Poster: response.Images.Poster, Backdrop: response.Images.Backdrop, Profile: response.Images.Profile, Still: response.Images.Still}
	for _, values := range sizes {
		if len(values) == 0 || len(values) > 32 {
			return ImageConfiguration{}, &Error{Code: InvalidResponse}
		}
		for _, value := range values {
			if !validImageSize(value) {
				return ImageConfiguration{}, &Error{Code: InvalidResponse}
			}
		}
	}
	return ImageConfiguration{base: response.Images.Base, sizes: sizes}, nil
}

func validImageSize(value string) bool {
	if value == "original" {
		return true
	}
	return len(value) >= 2 && len(value) <= 6 && (value[0] == 'w' || value[0] == 'h') && strings.IndexFunc(value[1:], func(r rune) bool { return r < '0' || r > '9' }) < 0
}

func (configuration ImageConfiguration) Sizes(kind ArtworkKind) []string {
	return slices.Clone(configuration.sizes[kind])
}

// ImageURL constructs a provider-only URL for the server artwork importer. A
// library client receives a Fileway asset reference after normal asset checks,
// never this URL or an arbitrary remote URL taken from a local NFO.
func (configuration ImageConfiguration) ImageURL(kind ArtworkKind, size, filePath string) (string, error) {
	if configuration.base == "" || !slices.Contains(configuration.sizes[kind], size) {
		return "", &Error{Code: InvalidRequest}
	}
	return tmdbImageURL(configuration.base, size, filePath)
}

func tmdbImageURL(base, size, filePath string) (string, error) {
	if len(filePath) < 2 || len(filePath) > 256 || filePath[0] != '/' {
		return "", &Error{Code: InvalidRequest}
	}
	name := filePath[1:]
	if strings.IndexFunc(name, func(r rune) bool {
		allowed := r >= 'a' && r <= 'z' || r >= 'A' && r <= 'Z' || r >= '0' && r <= '9' || r == '_' || r == '-' || r == '.'
		return !allowed
	}) >= 0 {
		return "", &Error{Code: InvalidRequest}
	}
	dot := strings.LastIndexByte(name, '.')
	if dot < 1 {
		return "", &Error{Code: InvalidRequest}
	}
	switch name[dot:] {
	case ".jpg", ".jpeg", ".png", ".webp":
	default:
		return "", &Error{Code: InvalidRequest}
	}
	return base + size + "/" + url.PathEscape(name), nil
}
