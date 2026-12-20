package fbhttp

import (
	"context"
	"crypto/rand"
	"encoding/base64"
	"errors"
	"fmt"
	"math"
	"sort"
	"strings"
	"sync"
	"time"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/mediascan"
	"golang.org/x/text/collate"
	"golang.org/x/text/language"
	"golang.org/x/text/unicode/norm"
)

// Snapshots contain authorized projections only. Capacity is deliberately
// bounded; an oversized query is deferred rather than presented as a complete
// ordering. They are process-local and never survive a server restart.
const (
	maxCatalogQuerySnapshots = 8
	maxCatalogSnapshotCards  = 10000
	maxCatalogSnapshotProofs = 50000
)

var (
	errCatalogSourceChecking     = errors.New("catalog source still requires verification")
	errCatalogProjectionDeferred = errors.New("catalog projection requires more work than one bounded pass")
)

type catalogWatchProof struct {
	access medialibrary.PlaybackAccess
	stamp  string
}

type catalogWatchWork struct {
	itemID, afterEdition, afterVariant, afterBinding string
	state                                            string
	initialized                                      bool
	candidate                                        *medialibrary.ContinueCandidate
	observedCandidates                               int
	moreCandidates                                   bool
	verifiedCandidate                                *medialibrary.ContinueCandidate
}

type catalogSnapshotWork struct {
	candidate                        medialibrary.BrowseCandidate
	visibility                       *catalogVisibilityCursor
	visibilityAccess                 *catalogAccess
	access                           catalogAccess
	accessReady                      bool
	projectionAttempts               int
	card                             *catalogCard
	nfoAfter, contextAfter           string
	nfoStage                         int
	hasNFO                           bool
	season, episode                  int
	episodeCandidate                 *medialibrary.SeriesEpisodeCandidate
	episodeSourceAfter               string
	episodeAccess                    *catalogAccess
	episodeWatch                     *catalogWatchWork
	watch                            *catalogWatchWork
	visibleEpisodes, watchedEpisodes int
	anyProgress                      bool
	updatedAt                        *int64
}

type catalogQuerySnapshot struct {
	mu                    sync.Mutex
	id                    string
	store                 *medialibrary.Store
	actor                 uint
	session               string
	scope                 string
	query                 string
	revision              int64
	expires               int64
	generation            int64
	afterID               string
	candidates            []medialibrary.BrowseCandidate
	work                  *catalogSnapshotWork
	cards                 []catalogCard
	checks                map[catalogSourceKey]*catalogSourceCheck
	metadata              map[catalogMetadataKey]catalogMetadataCheck
	watchProofs           []catalogWatchProof
	captureDetailContinue bool
	captureSeriesContinue bool
	seriesContinue        *catalogSeriesContinueProof
	seriesContinueUnknown bool
	ready                 bool
	facets                bool
}

var catalogQuerySnapshots = struct {
	sync.Mutex
	items map[string]*catalogQuerySnapshot
}{items: make(map[string]*catalogQuerySnapshot)}

func removeCatalogQuerySnapshot(id string) {
	catalogQuerySnapshots.Lock()
	delete(catalogQuerySnapshots.items, id)
	catalogQuerySnapshots.Unlock()
}

func newCatalogQuerySnapshot(ctx context.Context, v *catalogView, scope catalogSnapshot, query string, facets bool) (*catalogQuerySnapshot, error) {
	revision, err := v.d.store.MediaLibrary.CatalogReadRevision(ctx)
	if err != nil {
		return nil, err
	}
	raw := make([]byte, 18)
	if _, err := rand.Read(raw); err != nil {
		return nil, err
	}
	state := &catalogQuerySnapshot{id: base64.RawURLEncoding.EncodeToString(raw), store: v.d.store.MediaLibrary,
		actor: v.d.user.ID, session: v.d.deviceSession, scope: scope.scope, query: query, revision: revision,
		expires: time.Now().Add(catalogCursorTTL).UnixMilli(), checks: make(map[catalogSourceKey]*catalogSourceCheck),
		metadata: make(map[catalogMetadataKey]catalogMetadataCheck), facets: facets}
	catalogQuerySnapshots.Lock()
	defer catalogQuerySnapshots.Unlock()
	for id, prior := range catalogQuerySnapshots.items {
		if time.Now().UnixMilli() >= prior.expires {
			delete(catalogQuerySnapshots.items, id)
		}
	}
	if len(catalogQuerySnapshots.items) >= maxCatalogQuerySnapshots {
		var oldest *catalogQuerySnapshot
		for _, prior := range catalogQuerySnapshots.items {
			if prior.mu.TryLock() {
				prior.mu.Unlock()
				if oldest == nil || prior.expires < oldest.expires {
					oldest = prior
				}
			}
		}
		if oldest == nil {
			return nil, errCatalogWorkPending
		}
		delete(catalogQuerySnapshots.items, oldest.id)
	}
	catalogQuerySnapshots.items[state.id] = state
	return state, nil
}

func findCatalogQuerySnapshot(v *catalogView, scope catalogSnapshot, query, id string) (*catalogQuerySnapshot, error) {
	catalogQuerySnapshots.Lock()
	state := catalogQuerySnapshots.items[id]
	catalogQuerySnapshots.Unlock()
	if state == nil || time.Now().UnixMilli() >= state.expires {
		return nil, errCatalogCursorExpired
	}
	if state.store != v.d.store.MediaLibrary || state.actor != v.d.user.ID || state.session != v.d.deviceSession || state.scope != scope.scope || state.query != query {
		return nil, errCatalogCursor
	}
	return state, nil
}

func needsCatalogQuerySnapshot(req browseRequest) bool {
	return req.Sort == "title" || req.Sort == "released" || req.Sort == "rating" || req.WatchState != "" ||
		req.IdentificationSource != "" || req.Favorite || req.Query != "" && req.Sort != "id"
}

func catalogVisibleReleaseDate(fields map[string]medialibrary.MetadataField, year *int) string {
	for _, name := range []string{"premiered", "releasedate"} {
		if field, ok := fields[name]; ok && len(field.Values) > 0 {
			value := strings.TrimSpace(field.Values[0])
			if parsed, err := time.Parse(time.DateOnly, value); err == nil && parsed.Year() >= 1800 && parsed.Year() <= 2199 {
				return parsed.Format(time.DateOnly)
			}
		}
	}
	if year != nil {
		return fmt.Sprintf("%04d-01-01", *year)
	}
	return ""
}

// browseSnapshot advances bounded authorization work before it emits any
// globally ordered result. An empty preparing page includes a continuation.
func (v *catalogView) browseSnapshot(ctx context.Context, scope catalogSnapshot, req browseRequest, token string, facets bool) (page catalogCardPage, resultErr error) {
	query := browseQuery(req)
	if facets {
		query = "facets:" + query
	}
	cursor, err := newCatalogCursor(v.d, scope, query, token)
	if err != nil {
		return page, err
	}
	var state *catalogQuerySnapshot
	if token == "" {
		state, err = newCatalogQuerySnapshot(ctx, v, scope, query, facets)
	} else if cursor.SnapshotID == "" {
		return page, errCatalogCursor
	} else {
		state, err = findCatalogQuerySnapshot(v, scope, query, cursor.SnapshotID)
	}
	if errors.Is(err, errCatalogWorkPending) {
		return catalogCardPage{Items: []catalogCard{}, PageState: "deferred", StateReason: "snapshot_capacity_busy", Revision: catalogPublicRevision(v.d, scope, query, nil)}, nil
	}
	if err != nil {
		return page, err
	}
	state.mu.Lock()
	defer state.mu.Unlock()
	revision := state.revision
	v.queryRevision = &revision
	removeOnFailure := true
	defer func() {
		if removeOnFailure && (resultErr != nil || ctx.Err() != nil) {
			removeCatalogQuerySnapshot(state.id)
		}
	}()
	if token != "" && cursor.OrderRevision != state.generation {
		removeOnFailure = false
		return page, errCatalogCursorStale
	}
	if time.Now().UnixMilli() >= state.expires {
		return page, errCatalogCursorExpired
	}
	current, err := state.store.CatalogReadRevision(ctx)
	if err != nil || current != state.revision {
		if err != nil {
			return page, err
		}
		return page, errCatalogCursorStale
	}
	v.checks, v.metadataChecks = state.checks, state.metadata
	if !state.ready {
		if err := state.prepare(ctx, v, req); err != nil {
			if errors.Is(err, errCatalogSourceChecking) {
				removeCatalogQuerySnapshot(state.id)
				return catalogCardPage{Items: []catalogCard{}, PageState: "deferred", StateReason: "source_checking", Revision: catalogPublicRevision(v.d, scope, query, nil)}, nil
			}
			if errors.Is(err, errCatalogProjectionDeferred) {
				removeCatalogQuerySnapshot(state.id)
				return catalogCardPage{Items: []catalogCard{}, PageState: "deferred", StateReason: "projection_deferred", Revision: catalogPublicRevision(v.d, scope, query, nil)}, nil
			}
			return page, err
		}
		if len(state.cards) > maxCatalogSnapshotCards || len(state.checks)+len(state.metadata)+len(state.watchProofs) > maxCatalogSnapshotProofs {
			removeCatalogQuerySnapshot(state.id)
			return catalogCardPage{Items: []catalogCard{}, PageState: "deferred", StateReason: "snapshot_capacity_exceeded", Revision: catalogPublicRevision(v.d, scope, query, nil)}, nil
		}
	}
	current, err = state.store.CatalogReadRevision(ctx)
	if err != nil || current != state.revision {
		if err != nil {
			return page, err
		}
		return page, errCatalogCursorStale
	}
	page = catalogCardPage{Items: []catalogCard{}, PageState: "preparing", Revision: catalogPublicRevision(v.d, scope, query, state.id)}
	cursor.SnapshotID, cursor.Expires = state.id, state.expires
	if !state.ready {
		state.generation++
		cursor.OrderRevision = state.generation
		page.HasMore = true
		page.NextCursor, err = encodeCatalogCursor(v.d.settings.Key, cursor)
		return page, err
	}
	if err := v.revalidateSources(ctx); err != nil {
		return page, err
	}
	for _, proof := range state.watchProofs {
		_, stamp, err := openContinueTimeline(ctx, v.d, &proof.access)
		if err != nil || stamp != proof.stamp {
			if ctx.Err() != nil {
				return page, ctx.Err()
			}
			return page, errCatalogCursorStale
		}
	}
	current, err = state.store.CatalogReadRevision(ctx)
	if err != nil || current != state.revision {
		if err != nil {
			return page, err
		}
		return page, errCatalogCursorStale
	}
	page.PageState = "ready"
	if facets {
		page.Items = state.cards
		removeCatalogQuerySnapshot(state.id)
		return page, nil
	}
	offset := 0
	if cursor.AfterNumber != nil {
		offset = *cursor.AfterNumber
	}
	if offset < 0 || offset > len(state.cards) {
		return page, errCatalogCursor
	}
	end := min(offset+req.Limit, len(state.cards))
	page.Items = append(page.Items, state.cards[offset:end]...)
	if end < len(state.cards) {
		page.HasMore = true
		cursor.OrderRevision, cursor.AfterNumber = state.generation, &end
		page.NextCursor, err = encodeCatalogCursor(v.d.settings.Key, cursor)
	} else {
		removeCatalogQuerySnapshot(state.id)
	}
	return page, err
}

// leafAccess preserves legacy partial-page behavior; snapshot construction
// retains the best authorized source and its continuation across requests.
func retainSnapshotAccess(previous **catalogAccess, current catalogAccess) {
	current.sourceState, current.playable = current.sourceScanPriorState, current.sourceScanPriorPlayable
	current.sourceScanPending = false
	if *previous == nil || snapshotSourceRank(current.sourceState) < snapshotSourceRank((*previous).sourceState) {
		copy := current
		*previous = &copy
	}
}

func snapshotSourceRank(state mediascan.ReferenceState) int {
	if state == mediascan.ReferenceState("checking") {
		return 4
	}
	return sourceStateRank(state)
}

func finishSnapshotAccess(previous **catalogAccess, current catalogAccess, visible bool) (catalogAccess, bool) {
	if *previous != nil && (!visible || snapshotSourceRank((*previous).sourceState) < snapshotSourceRank(current.sourceState)) {
		current, visible = **previous, true
	}
	*previous = nil
	return current, visible
}

func (v *catalogView) verifyQueryRevision(ctx context.Context) error {
	if v.queryRevision == nil {
		return nil
	}
	current, err := v.d.store.MediaLibrary.CatalogReadRevision(ctx)
	if err != nil {
		return err
	}
	if current != *v.queryRevision {
		return errCatalogCursorStale
	}
	return nil
}

// Details may publish an effective state only after every visible episode and
// any contributing native timeline has been checked. Large/incomplete reads
// remain "checking"; the explicit manual state stays unchanged on the wire.
func (v *catalogView) projectEffectiveWatchState(ctx context.Context, library *medialibrary.Library, candidate medialibrary.BrowseCandidate, card *catalogCard) error {
	if candidate.Kind == "season" {
		return nil
	}
	revision, err := v.d.store.MediaLibrary.CatalogReadRevision(ctx)
	if err != nil {
		return err
	}
	owner := library.OwnerUserID == v.d.user.ID
	detailType := (candidate.Kind == "movie" || candidate.Kind == "video") && owner
	seriesType := candidate.Kind == "series" && owner
	state := &catalogQuerySnapshot{store: v.d.store.MediaLibrary, actor: v.d.user.ID,
		captureDetailContinue: detailType || seriesType, captureSeriesContinue: seriesType}
	work := &catalogSnapshotWork{candidate: candidate, card: card, season: -1, episode: -1}
	done, err := state.itemProgress(ctx, v, library, browseRequest{WatchState: "watched"}, work)
	if errors.Is(err, errCatalogSourceChecking) {
		return nil
	}
	if err != nil {
		return err
	}
	if !done || work.watch == nil {
		return nil
	}
	current, err := v.d.store.MediaLibrary.CatalogReadRevision(ctx)
	if err != nil {
		return err
	}
	if current != revision {
		return errCatalogCursorStale
	}
	card.EffectiveWatchState = work.watch.state
	v.watchProofs = append(v.watchProofs, state.watchProofs...)
	if detailType &&
		card.EffectiveWatchState == "in_progress" && work.watch.observedCandidates == 1 &&
		work.watch.verifiedCandidate != nil && len(state.watchProofs) == 1 {
		v.detailContinue = &catalogDetailContinueProof{*work.watch.verifiedCandidate, state.watchProofs[0]}
	}
	if seriesType && card.EffectiveWatchState == "in_progress" && !state.seriesContinueUnknown {
		v.seriesContinue = state.seriesContinue
	}
	v.queryRevision = &revision
	return nil
}

func (s *catalogQuerySnapshot) prepare(ctx context.Context, v *catalogView, req browseRequest) error {
	for v.budget.remaining > catalogContinuationReserve {
		if err := ctx.Err(); err != nil {
			return err
		}
		if s.work == nil {
			if len(s.candidates) == 0 {
				page, err := s.store.ListBrowseCandidates(ctx, s.actor, medialibrary.BrowseCandidateOptions{
					LibraryID: req.LibraryID, OnlyOwned: mediaSharingDisabled(v.d), FavoriteOnly: req.Favorite, Sort: "id", AfterID: s.afterID, Limit: 100})
				if err != nil {
					return err
				}
				if len(page.Items) == 0 {
					sortCatalogSnapshot(s.cards, req)
					s.ready = true
					return nil
				}
				s.candidates = page.Items
			}
			v.budget.take()
			s.work = &catalogSnapshotWork{candidate: s.candidates[0], season: -1, episode: -1}
			s.candidates = s.candidates[1:]
		}
		done, err := s.prepareItem(ctx, v, req, s.work)
		if err != nil {
			return err
		}
		if !done {
			return nil
		}
		s.afterID = s.work.candidate.ID
		s.work = nil
		if len(s.cards) > maxCatalogSnapshotCards || len(s.checks)+len(s.metadata)+len(s.watchProofs) > maxCatalogSnapshotProofs {
			return nil
		}
	}
	return nil
}

func (s *catalogQuerySnapshot) prepareItem(ctx context.Context, v *catalogView, req browseRequest, w *catalogSnapshotWork) (bool, error) {
	library, err := s.store.GetLibrary(ctx, s.actor, w.candidate.LibraryID)
	if err != nil || !mediaLibraryAccessAllowed(v.d, library) {
		if err != nil {
			return false, err
		}
		return false, medialibrary.ErrNotFound
	}
	if w.card == nil && !w.accessReady {
		var access catalogAccess
		var visible, complete bool
		if w.candidate.Kind == "series" {
			access, visible, complete, w.visibility, err = v.containerAccess(ctx, library, w.candidate.ID, w.candidate.ID, "", w.visibility)
		} else {
			after := ""
			if w.visibility != nil {
				after = w.visibility.SourceAfter
			}
			var next string
			access, visible, complete, next, err = v.leafAccess(ctx, library, w.candidate.ID, after)
			if !complete {
				w.visibility = &catalogVisibilityCursor{ItemID: w.candidate.ID, SourceAfter: next}
			}
		}
		if err != nil {
			return false, err
		}
		if access.sourceScanPending {
			retainSnapshotAccess(&w.visibilityAccess, access)
			if w.visibility == nil {
				w.visibility = &catalogVisibilityCursor{ItemID: w.candidate.ID}
			}
			w.visibility.SourceAfter = access.sourceScanAfter
			return false, nil
		}
		if !complete {
			return false, nil
		}
		access, visible = finishSnapshotAccess(&w.visibilityAccess, access, visible)
		if visible && access.sourceState == mediascan.ReferenceState("checking") {
			return false, errCatalogSourceChecking
		}
		if !visible {
			return true, nil
		}
		w.access, w.accessReady = access, true
	}
	if w.card == nil {
		access := w.access
		access.budget, access.view = v.budget, v
		card, err := v.projectCard(ctx, library, w.candidate, access, false)
		if errors.Is(err, errCatalogWorkPending) {
			w.projectionAttempts++
			if w.projectionAttempts > 1 {
				return false, errCatalogProjectionDeferred
			}
			return false, nil
		}
		if err != nil {
			return false, err
		}
		if card.classificationIncomplete {
			w.projectionAttempts++
			if w.projectionAttempts > 1 {
				return false, errCatalogProjectionDeferred
			}
			return false, nil
		}
		w.card = &card
	}
	if req.IdentificationSource != "" && w.nfoStage < 2 {
		done, err := s.identificationEvidence(ctx, v, library, w)
		if err != nil || !done {
			return false, err
		}
	}
	if req.Sort == "updated" || req.WatchState != "" {
		done, err := s.itemProgress(ctx, v, library, req, w)
		if err != nil || !done {
			return false, err
		}
	}
	card := *w.card
	if req.WatchState != "" && w.watch != nil {
		card.EffectiveWatchState = w.watch.state
	}
	filterReq := req
	if s.facets {
		filterReq.Kind, filterReq.Genre, filterReq.Country = "", "", ""
	}
	match := (filterReq.Kind == "" || filterReq.Kind == card.StructureKind) && (req.MatchState == "" || req.MatchState == card.MatchState) &&
		catalogSearchMatches(req.Query, card.Title, card.OriginalTitle) && catalogFacetMatches(filterReq, card) &&
		(!req.Favorite || card.UserState != nil && card.UserState.Favorite)
	if req.IdentificationSource != "" {
		match = match && (req.IdentificationSource == "nfo" && w.hasNFO || req.IdentificationSource == "tmdb" && card.hasTMDB ||
			req.IdentificationSource == "unmatched" && !w.hasNFO && !card.hasTMDB)
	}
	if req.WatchState != "" {
		match = match && w.watch != nil && w.watch.state == req.WatchState
	}
	if req.Sort == "updated" {
		match = match && card.SeriesUpdatedAt != nil
	}
	if match {
		s.cards = append(s.cards, card)
	}
	return true, nil
}

func (s *catalogQuerySnapshot) identificationEvidence(ctx context.Context, v *catalogView, library *medialibrary.Library, w *catalogSnapshotWork) (bool, error) {
	for v.budget.remaining > catalogContinuationReserve && w.nfoStage < 2 {
		if w.nfoStage == 0 {
			page, err := s.store.ListItemMetadataSourceAccess(ctx, s.actor, library.ID, w.candidate.ID, w.nfoAfter, min(100, v.budget.remaining-catalogContinuationReserve))
			if err != nil {
				return false, err
			}
			for _, entry := range page.Items {
				v.budget.take()
				w.nfoAfter = entry.ID
				if !entry.Current || entry.Status != "applied" || entry.Kind != "movie" && entry.Kind != "tvshow" {
					continue
				}
				_, allowed, err := v.checkMetadata(ctx, library, entry)
				if err != nil {
					return false, err
				}
				if allowed {
					w.hasNFO, w.nfoStage = true, 2
					return true, nil
				}
			}
			if page.NextCursor == "" {
				w.nfoStage = 1
			}
		} else {
			if w.candidate.Kind != "series" {
				w.nfoStage = 2
				break
			}
			page, err := s.store.ListDirectoryContextSources(ctx, s.actor, library.ID, w.candidate.ID, w.contextAfter, min(100, v.budget.remaining-catalogContinuationReserve))
			if err != nil {
				return false, err
			}
			for _, entry := range page.Items {
				v.budget.take()
				w.contextAfter = entry.ID
				_, allowed, err := v.checkMetadata(ctx, library, entry)
				if err != nil {
					return false, err
				}
				if allowed {
					w.hasNFO, w.nfoStage = true, 2
					return true, nil
				}
			}
			if page.NextCursor == "" {
				w.nfoStage = 2
			}
		}
	}
	return w.nfoStage == 2, nil
}

func (s *catalogQuerySnapshot) itemProgress(ctx context.Context, v *catalogView, library *medialibrary.Library, req browseRequest, w *catalogSnapshotWork) (bool, error) {
	if w.candidate.Kind != "series" {
		if req.Sort == "updated" {
			return true, nil
		}
		if w.watch == nil {
			w.watch = &catalogWatchWork{itemID: w.candidate.ID}
		}
		return s.watchItem(ctx, v, library, w.watch)
	}
	// An explicit series decision wins over episode-derived state.
	if w.watch == nil && req.WatchState != "" && w.card.UserState != nil && w.card.UserState.ManualWatched != nil && *w.card.UserState.ManualWatched {
		w.watch = &catalogWatchWork{itemID: w.candidate.ID, initialized: true, state: "watched"}
	}
	if req.Sort != "updated" && w.watch != nil {
		return true, nil
	}
	for v.budget.remaining > catalogContinuationReserve {
		if w.episodeCandidate == nil {
			items, _, err := s.store.ListSeriesEpisodeCandidates(ctx, s.actor, library.ID, w.candidate.ID, "", w.season, w.episode, 1)
			if err != nil {
				return false, err
			}
			if len(items) == 0 {
				w.card.SeriesUpdatedAt = w.updatedAt
				if req.WatchState != "" && w.watch == nil {
					state := "unwatched"
					if w.visibleEpisodes > 0 && w.watchedEpisodes == w.visibleEpisodes {
						state = "watched"
					} else if w.anyProgress {
						state = "in_progress"
					}
					w.watch = &catalogWatchWork{itemID: w.candidate.ID, initialized: true, state: state}
				}
				return true, nil
			}
			v.budget.take()
			item := items[0]
			w.episodeCandidate = &item
		}
		item := w.episodeCandidate
		access, visible, complete, next, err := v.leafAccess(ctx, library, item.EpisodeID, w.episodeSourceAfter)
		if err != nil {
			return false, err
		}
		if access.sourceScanPending {
			retainSnapshotAccess(&w.episodeAccess, access)
			w.episodeSourceAfter = access.sourceScanAfter
			return false, nil
		}
		if !complete {
			w.episodeSourceAfter = next
			return false, nil
		}
		access, visible = finishSnapshotAccess(&w.episodeAccess, access, visible)
		if visible && access.sourceState == mediascan.ReferenceState("checking") {
			return false, errCatalogSourceChecking
		}
		if visible {
			if w.updatedAt == nil || item.FirstAddedAt > *w.updatedAt {
				value := item.FirstAddedAt
				w.updatedAt = &value
			}
			if req.WatchState != "" && w.watch == nil {
				// Keep per-episode work in a separate slot until complete.
				if w.episodeWatch == nil {
					w.episodeWatch = &catalogWatchWork{itemID: item.EpisodeID}
				}
				current := w.episodeWatch
				before := len(s.watchProofs)
				done, err := s.watchItem(ctx, v, library, current)
				if err != nil || !done {
					return false, err
				}
				if s.captureSeriesContinue {
					s.observeSeriesContinue(w.candidate.ID, *item, access, current, s.watchProofs[before:])
				}
				w.visibleEpisodes++
				if current.state == "watched" {
					w.watchedEpisodes++
					w.anyProgress = true
				} else if current.state == "in_progress" {
					w.anyProgress = true
				}
				w.episodeWatch = nil
			}
		}
		w.season, w.episode = item.SeasonNumber, item.EpisodeNumber
		w.episodeCandidate, w.episodeSourceAfter = nil, ""
	}
	return false, nil
}

func (s *catalogQuerySnapshot) watchItem(ctx context.Context, v *catalogView, library *medialibrary.Library, w *catalogWatchWork) (bool, error) {
	if !w.initialized {
		state, err := s.store.GetUserState(ctx, s.actor, library.ID, w.itemID)
		if err != nil {
			return false, err
		}
		w.initialized, w.state = true, "unwatched"
		if state.ManualWatched != nil && *state.ManualWatched && state.SeriesWatchResetRevision == state.CurrentSeriesWatchResetRevision {
			w.state = "watched"
			return true, nil
		}
	}
	for v.budget.remaining > catalogContinuationReserve {
		if w.candidate == nil {
			items, more, err := s.store.ListItemWatchCandidates(ctx, s.actor, library.ID, w.itemID, w.afterEdition, w.afterVariant, 1)
			if err != nil {
				return false, err
			}
			if len(items) == 0 {
				return true, nil
			}
			v.budget.take()
			candidate := items[0]
			w.candidate = &candidate
			if s.captureDetailContinue {
				w.observedCandidates++
				w.moreCandidates = more
			}
		}
		candidate := w.candidate
		if v.budget.remaining <= catalogContinuationReserve {
			return false, nil
		}
		page, err := s.store.ListPlaybackAccess(ctx, s.actor, library.ID, w.itemID, candidate.EditionID, candidate.VariantID, w.afterBinding, min(100, v.budget.remaining-catalogContinuationReserve))
		if err != nil {
			return false, err
		}
		found := false
		for _, evidence := range page.Items {
			v.budget.take()
			w.afterBinding = evidence.BindingID
			_, stamp, err := openContinueTimeline(ctx, v.d, &evidence)
			if err != nil || !candidate.Matches(&evidence, stamp) {
				if ctx.Err() != nil {
					return false, ctx.Err()
				}
				continue
			}
			s.watchProofs = append(s.watchProofs, catalogWatchProof{access: evidence, stamp: stamp})
			found = true
			if candidate.Completed {
				w.state = "watched"
				return true, nil
			}
			w.state = "in_progress"
			if s.captureDetailContinue {
				w.verifiedCandidate = candidate
			}
			break
		}
		if page.NextCursor != "" && !found {
			continue
		}
		w.afterEdition, w.afterVariant, w.afterBinding = candidate.EditionID, candidate.VariantID, ""
		w.candidate = nil
	}
	return false, nil
}

func sortCatalogSnapshot(cards []catalogCard, req browseRequest) {
	collator := collate.New(language.SimplifiedChinese)
	desc := req.Direction == "desc" || req.Sort == "newest" || req.Sort == "updated"
	sort.Slice(cards, func(i, j int) bool {
		a, b := cards[i], cards[j]
		cmp, knownA, knownB := 0, true, true
		switch req.Sort {
		case "title":
			cmp = collator.CompareString(norm.NFKC.String(a.sortTitle), norm.NFKC.String(b.sortTitle))
		case "released":
			knownA, knownB = a.releaseDate != "", b.releaseDate != ""
			cmp = strings.Compare(a.releaseDate, b.releaseDate)
		case "rating":
			ra, oka := comparableCatalogRating(a.PrimaryRating)
			rb, okb := comparableCatalogRating(b.PrimaryRating)
			knownA, knownB = oka, okb
			if ra < rb {
				cmp = -1
			} else if ra > rb {
				cmp = 1
			}
		case "newest":
			if a.FirstAddedAt < b.FirstAddedAt {
				cmp = -1
			} else if a.FirstAddedAt > b.FirstAddedAt {
				cmp = 1
			}
		case "updated":
			knownA, knownB = a.SeriesUpdatedAt != nil, b.SeriesUpdatedAt != nil
			if knownA && knownB {
				if *a.SeriesUpdatedAt < *b.SeriesUpdatedAt {
					cmp = -1
				} else if *a.SeriesUpdatedAt > *b.SeriesUpdatedAt {
					cmp = 1
				}
			}
		}
		if knownA != knownB {
			return knownA
		}
		if cmp != 0 {
			if desc {
				return cmp > 0
			}
			return cmp < 0
		}
		if a.Ref.LibraryID != b.Ref.LibraryID {
			return a.Ref.LibraryID < b.Ref.LibraryID
		}
		return a.Ref.ItemID < b.Ref.ItemID
	})
}

func comparableCatalogRating(rating *catalogRating) (float64, bool) {
	if rating == nil || rating.Metric != "user_average" || rating.Value == nil || rating.Scale == nil ||
		math.IsNaN(*rating.Value) || math.IsInf(*rating.Value, 0) || math.IsNaN(*rating.Scale) || math.IsInf(*rating.Scale, 0) ||
		*rating.Scale <= 0 || *rating.Value < 0 || *rating.Value > *rating.Scale {
		return 0, false
	}
	return *rating.Value / *rating.Scale, true
}
