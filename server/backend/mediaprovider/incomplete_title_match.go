package mediaprovider

import (
	"cmp"
	"context"
	"encoding/json"
	"slices"
	"strconv"
	"strings"
	"unicode"

	"golang.org/x/text/encoding/simplifiedchinese"
	"golang.org/x/text/unicode/norm"
)

const (
	maxIncompleteTitleQueries       = 2
	maxIncompleteTitlePages         = 3
	maxIncompleteTitleDiscoverPages = 5
	maxIncompleteTitleMatches       = 6
)

type incompleteTokenKind uint8

const (
	tokenHan incompleteTokenKind = iota
	tokenDigit
	tokenUpper
	tokenLower
)

type incompleteToken struct {
	raw  rune
	kind incompleteTokenKind
}

type incompleteTitlePattern struct {
	tokens  []incompleteToken
	queries []string
}

func (pattern incompleteTitlePattern) valid() bool {
	return len(pattern.tokens) >= 2
}

var hanPinyinOverrides = map[rune]string{
	'长': "cz", '重': "cz", '行': "xh", '乐': "ly", '藏': "cz", '传': "cz", '还': "hx", '和': "hx",
	'弹': "dt", '奇': "qj", '朝': "cz", '调': "dt", '秘': "mb", '强': "qj", '省': "sx", '盛': "sc",
	'宿': "sx", '提': "td", '系': "xj", '降': "jx", '校': "xj", '解': "jx", '折': "zs", '阿': "ae",
	'艾': "ay", '堡': "bp", '便': "bp", '屏': "pb", '泊': "bp", '参': "cs", '颤': "cz", '单': "dsc",
	'恶': "ew", '给': "gj", '龟': "gjq", '会': "hk", '稽': "jq", '见': "jx", '率': "ls", '蔓': "mw",
	'弄': "nl", '炮': "pb", '瀑': "pb", '栖': "qx", '区': "qo", '刹': "sc", '厦': "sx", '识': "sz",
	'说': "sy", '汤': "ts", '尉': "wy", '吓': "xh", '纤': "xq", '巷': "xh", '轧': "zy", '曾': "zc",
	'卡': "kq", '圈': "qj",
	'與': "y", '戰': "z", '為': "w", '俠': "x", '傑': "j", '麗': "l", '龍': "l", '夢': "m",
	'愛': "a", '國': "g", '電': "d", '影': "y", '雲': "y", '風': "f", '殺': "s", '驚': "j",
	'隊': "d", '長': "cz", '鋼': "g", '鐵': "t", '蜘': "z", '蛛': "z", '蝙': "b", '蝠': "f",
	'超': "c", '復': "f", '仇': "c", '聯': "l", '盟': "m", '終': "z", '局': "j", '無': "w", '限': "x",
}

var gb2312InitialBounds = []struct {
	start   uint16
	initial byte
}{
	{0xB0A1, 'a'}, {0xB0C5, 'b'}, {0xB2C1, 'c'}, {0xB4EE, 'd'},
	{0xB6EA, 'e'}, {0xB7A2, 'f'}, {0xB8C1, 'g'}, {0xB9FE, 'h'},
	{0xBBF7, 'j'}, {0xBFA6, 'k'}, {0xC0AC, 'l'}, {0xC2E8, 'm'},
	{0xC4C3, 'n'}, {0xC5B6, 'o'}, {0xC5BE, 'p'}, {0xC6DA, 'q'},
	{0xC8BB, 'r'}, {0xC8F6, 's'}, {0xCBFA, 't'}, {0xCDDA, 'w'},
	{0xCEF4, 'x'}, {0xD1B9, 'y'}, {0xD4D1, 'z'},
}

func hanPinyinInitials(r rune) (string, bool) {
	override, hasOverride := hanPinyinOverrides[r]
	var gbInitial byte
	if encoded, err := simplifiedchinese.GB18030.NewEncoder().Bytes([]byte(string(r))); err == nil && len(encoded) == 2 {
		code := uint16(encoded[0])<<8 | uint16(encoded[1])
		if code >= 0xB0A1 && code <= 0xD7F9 {
			for i := len(gb2312InitialBounds) - 1; i >= 0; i-- {
				if code >= gb2312InitialBounds[i].start {
					gbInitial = gb2312InitialBounds[i].initial
					break
				}
			}
		}
	}
	if !hasOverride && gbInitial == 0 {
		return "", false
	}
	if hasOverride && gbInitial != 0 && !strings.ContainsRune(override, rune(gbInitial)) {
		return override + string(gbInitial), true
	}
	if hasOverride {
		return override, true
	}
	return string(gbInitial), true
}

func parseIncompleteTitlePattern(title string) incompleteTitlePattern {
	var tokens []incompleteToken
	var runs []string
	var run strings.Builder
	hanCount, digitCount, upperCount, lowerCount := 0, 0, 0, 0
	consecutiveLatin, maxConsecutiveLatin := 0, 0
	flush := func() {
		if run.Len() != 0 {
			runs = append(runs, run.String())
			run.Reset()
		}
	}
	for _, r := range norm.NFKC.String(strings.TrimSpace(title)) {
		switch {
		case unicode.IsSpace(r) || unicode.IsPunct(r) || unicode.IsSymbol(r):
			flush()
			consecutiveLatin = 0
		case unicode.Is(unicode.Han, r):
			tokens = append(tokens, incompleteToken{raw: r, kind: tokenHan})
			run.WriteRune(r)
			hanCount++
			consecutiveLatin = 0
		case r >= '0' && r <= '9':
			tokens = append(tokens, incompleteToken{raw: r, kind: tokenDigit})
			run.WriteRune(r)
			digitCount++
			consecutiveLatin = 0
		case r >= 'A' && r <= 'Z':
			tokens = append(tokens, incompleteToken{raw: r, kind: tokenUpper})
			run.WriteRune(r)
			upperCount++
			consecutiveLatin++
			if consecutiveLatin > maxConsecutiveLatin {
				maxConsecutiveLatin = consecutiveLatin
			}
		case r >= 'a' && r <= 'z':
			flush()
			tokens = append(tokens, incompleteToken{raw: r, kind: tokenLower})
			lowerCount++
			consecutiveLatin++
			if consecutiveLatin > maxConsecutiveLatin {
				maxConsecutiveLatin = consecutiveLatin
			}
		default:
			return incompleteTitlePattern{}
		}
	}
	flush()
	if len(tokens) < 2 || len(tokens) > 24 || hanCount < 1 {
		return incompleteTitlePattern{}
	}
	visible := hanCount + digitCount + upperCount
	allCapsMasked := lowerCount == 0 && hanCount >= 2 && upperCount >= 2 && maxConsecutiveLatin == 1
	if !allCapsMasked && (lowerCount == 0 || lowerCount > visible*2) {
		return incompleteTitlePattern{}
	}
	slices.SortStableFunc(runs, func(a, b string) int { return cmp.Compare(len(b), len(a)) })
	queries := make([]string, 0, maxIncompleteTitleQueries)
	if len(runs) > 1 {
		combined := strings.Join(runs, " ")
		if !slices.Contains(queries, combined) {
			queries = append(queries, combined)
		}
	}
	for _, query := range runs {
		if !slices.Contains(queries, query) {
			queries = append(queries, query)
		}
	}
	if len(queries) > maxIncompleteTitleQueries {
		queries = queries[:maxIncompleteTitleQueries]
	}
	return incompleteTitlePattern{tokens: tokens, queries: queries}
}

func (pattern incompleteTitlePattern) matches(title string) bool {
	if !pattern.valid() {
		return false
	}
	var candidate []rune
	for _, r := range norm.NFKC.String(title) {
		switch {
		case unicode.IsSpace(r) || unicode.IsPunct(r) || unicode.IsSymbol(r):
			continue
		case unicode.Is(unicode.Han, r), r >= '0' && r <= '9', r >= 'A' && r <= 'Z', r >= 'a' && r <= 'z':
			candidate = append(candidate, r)
		default:
			return false
		}
	}
	if len(candidate) != len(pattern.tokens) {
		return false
	}
	for i, token := range pattern.tokens {
		cand := candidate[i]
		switch token.kind {
		case tokenHan, tokenDigit:
			if cand != token.raw {
				return false
			}
		case tokenLower:
			if unicode.Is(unicode.Han, cand) {
				initials, known := hanPinyinInitials(cand)
				if known && !strings.ContainsRune(initials, token.raw) {
					return false
				}
			} else if (cand >= 'A' && cand <= 'Z') || (cand >= 'a' && cand <= 'z') {
				if unicode.ToLower(cand) != token.raw {
					return false
				}
			} else {
				return false
			}
		case tokenUpper:
			if (cand >= 'A' && cand <= 'Z') || (cand >= 'a' && cand <= 'z') {
				if unicode.ToLower(cand) != unicode.ToLower(token.raw) {
					return false
				}
			} else if unicode.Is(unicode.Han, cand) {
				initials, known := hanPinyinInitials(cand)
				if known && !strings.ContainsRune(initials, unicode.ToLower(token.raw)) {
					return false
				}
			} else {
				return false
			}
		}
	}
	return true
}

func documentMatchesIncompletePattern(pattern incompleteTitlePattern, document Document) bool {
	if pattern.matches(textField(document, "title")) || pattern.matches(textField(document, "original_title")) {
		return true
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
	for _, entry := range titles {
		if pattern.matches(entry.Title) {
			return true
		}
	}
	return false
}

func (client *TMDBClient) resolveIncompleteMovieTitle(ctx context.Context, input AutomaticMatchInput, language string,
	authorize func(context.Context) error) (AutomaticMatch, bool, error) {
	if input.Kind != Movie || input.Year == 0 || input.DurationMs <= 0 {
		return AutomaticMatch{}, false, nil
	}
	pattern := parseIncompleteTitlePattern(input.Title)
	if !pattern.valid() {
		return AutomaticMatch{}, false, nil
	}
	matches := make(map[EntityRef]Document)
	collect := func(items []Document) bool {
		for _, document := range items {
			if document.Entity.Kind != Movie || !pattern.matches(textField(document, "title")) &&
				!pattern.matches(textField(document, "original_title")) {
				continue
			}
			matches[document.Entity] = document
			if len(matches) > maxIncompleteTitleMatches {
				return true
			}
		}
		return false
	}
	searchSawResults := false
	searchOverflowed := false
	for _, query := range pattern.queries {
		for pageNumber := 1; pageNumber <= maxIncompleteTitlePages; pageNumber++ {
			if err := authorize(ctx); err != nil {
				return AutomaticMatch{}, true, err
			}
			page, err := client.Search(ctx, SearchQuery{Kind: Movie, Title: query, Year: input.Year,
				Language: language, Region: input.Region, Page: pageNumber})
			if err != nil {
				return AutomaticMatch{}, true, err
			}
			if len(page.Items) > 0 {
				searchSawResults = true
			}
			if page.TotalPages > maxIncompleteTitlePages {
				searchOverflowed = true
				break
			}
			if collect(page.Items) {
				return AutomaticMatch{State: AutoNeedsReview, Reason: "ambiguous_candidates"}, true, nil
			}
			if pageNumber >= page.TotalPages {
				break
			}
		}
	}
	if len(matches) == 0 && (!searchSawResults || searchOverflowed) {
		for pageNumber := 1; pageNumber <= maxIncompleteTitleDiscoverPages; pageNumber++ {
			if err := authorize(ctx); err != nil {
				return AutomaticMatch{}, true, err
			}
			page, err := client.Discover(ctx, DiscoverQuery{Kind: Movie, Year: input.Year,
				Language: language, SortBy: "popularity.desc", Page: pageNumber})
			if err != nil {
				return AutomaticMatch{}, true, err
			}
			if collect(page.Items) {
				return AutomaticMatch{State: AutoNeedsReview, Reason: "ambiguous_candidates"}, true, nil
			}
			if pageNumber >= page.TotalPages {
				break
			}
		}
	}
	if len(matches) == 0 {
		return AutomaticMatch{State: AutoNoMatch, Reason: "title_not_found"}, true, nil
	}
	type runtimeCandidate struct {
		match      AutomaticMatch
		difference int64
	}
	var candidates []runtimeCandidate
	yearConflict, runtimeUnknown := false, false
	for _, document := range matches {
		if err := authorize(ctx); err != nil {
			return AutomaticMatch{}, true, err
		}
		detail, err := client.Fetch(ctx, document.Entity, FetchOptions{Language: language, Parts: []Part{Credits, ExternalIDs, Images, AlternativeTitles}})
		if err != nil {
			if providerErrorIs(err, NotFound) {
				continue
			}
			return AutomaticMatch{}, true, err
		}
		projection, err := ProjectTMDB(detail)
		if err != nil {
			return AutomaticMatch{}, true, err
		}
		if year := projection.Item.Fields["year"]; len(year) == 0 || year[0] != strconv.Itoa(input.Year) {
			yearConflict = true
			continue
		}
		if !documentMatchesIncompletePattern(pattern, detail) {
			continue
		}
		runtime := documentRuntimeMinutes(detail)
		if runtime == 0 {
			runtimeUnknown = true
			continue
		}
		candidates = append(candidates, runtimeCandidate{match: AutomaticMatch{State: AutoMatched, Document: detail, Projection: projection,
			Evidence: []string{"incomplete_title_shape", "year_match"}}, difference: runtimeDifferenceMs(input.DurationMs, runtime)})
	}
	if len(candidates) > 1 {
		slices.SortStableFunc(candidates, func(a, b runtimeCandidate) int {
			if order := cmp.Compare(a.difference, b.difference); order != 0 {
				return order
			}
			if a.match.Document.Entity.Provider != b.match.Document.Entity.Provider {
				return strings.Compare(a.match.Document.Entity.Provider, b.match.Document.Entity.Provider)
			}
			if a.match.Document.Entity.Kind != b.match.Document.Entity.Kind {
				return strings.Compare(string(a.match.Document.Entity.Kind), string(b.match.Document.Entity.Kind))
			}
			return cmp.Compare(a.match.Document.Entity.ID, b.match.Document.Entity.ID)
		})
		best := candidates[0]
		tied := false
		for _, candidate := range candidates[1:] {
			switch {
			case candidate.difference < best.difference:
				best, tied = candidate, false
			case candidate.difference == best.difference:
				tied = true
			}
		}
		if tied {
			matches := make([]MatchCandidate, 0, len(candidates))
			for _, candidate := range candidates {
				matches = append(matches, candidateFromDocument(candidate.match.Document, candidate.match.Projection, candidate.match.Evidence))
			}
			return AutomaticMatch{State: AutoNeedsReview, Reason: "ambiguous_candidates", Candidates: matches}, true, nil
		}
		candidates = []runtimeCandidate{best}
	}
	if len(candidates) == 1 {
		result := candidates[0].match
		result.Evidence = append(result.Evidence, "closest_runtime")
		if candidates[0].difference <= int64(runtimeToleranceMinutes(documentRuntimeMinutes(result.Document)))*60_000 {
			result.Evidence = append(result.Evidence, "runtime_match")
		} else {
			result.Evidence = append(result.Evidence, "runtime_difference")
		}
		result.Evidence = append(result.Evidence, "unique_candidate")
		result.Candidates = []MatchCandidate{candidateFromDocument(result.Document, result.Projection, result.Evidence)}
		return result, true, nil
	}
	if yearConflict {
		return AutomaticMatch{State: AutoNeedsReview, Reason: "title_year_conflict"}, true, nil
	}
	if runtimeUnknown {
		return AutomaticMatch{State: AutoNeedsReview, Reason: "runtime_unknown"}, true, nil
	}
	return AutomaticMatch{State: AutoNeedsReview, Reason: "title_not_found"}, true, nil
}

func documentRuntimeMinutes(document Document) int {
	var runtime int
	if json.Unmarshal(document.Fields["runtime"], &runtime) != nil || runtime <= 0 || runtime > 7*24*60 {
		return 0
	}
	return runtime
}

func runtimeDifferenceMs(durationMs int64, runtimeMinutes int) int64 {
	difference := durationMs - int64(runtimeMinutes)*60_000
	if difference < 0 {
		return -difference
	}
	return difference
}

func runtimeToleranceMinutes(runtimeMinutes int) int {
	return max(1, min(3, runtimeMinutes/20))
}

func runtimeMatches(durationMs int64, runtimeMinutes int) bool {
	return runtimeDifferenceMs(durationMs, runtimeMinutes) <= int64(runtimeToleranceMinutes(runtimeMinutes))*60_000
}
