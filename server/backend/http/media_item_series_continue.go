package fbhttp

import (
	"context"
	"fmt"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
	"github.com/Kkwans/nas-file-browser/backend/mediascan"
)

type catalogSeriesContinueProof struct {
	seriesID string
	episode  medialibrary.SeriesEpisodeCandidate
	proof    catalogDetailContinueProof
}

type catalogSeriesDetailContinue struct {
	SeriesID      string `json:"seriesId"`
	SeasonID      string `json:"seasonId"`
	EpisodeID     string `json:"episodeId"`
	OrderID       string `json:"orderId"`
	OrderRevision int64  `json:"orderRevision"`
	SeasonNumber  int    `json:"seasonNumber"`
	EpisodeNumber int    `json:"episodeNumber"`
	catalogDetailContinue
}

// Called only by the owned series detail's existing bounded, request-local
// traversal. A visible but unresolved/multiversion candidate is not proof of a
// unique next action. Do not choose between multiple partially watched episodes.
func (s *catalogQuerySnapshot) observeSeriesContinue(seriesID string, episode medialibrary.SeriesEpisodeCandidate, source catalogAccess,
	w *catalogWatchWork, proofs []catalogWatchProof) {
	if s.seriesContinueUnknown || w.observedCandidates == 0 {
		return
	}
	discard := func() {
		s.seriesContinue, s.seriesContinueUnknown = nil, true
	}
	if w.observedCandidates != 1 || w.moreCandidates || len(proofs) != 1 {
		discard()
		return
	}
	if w.state == "watched" {
		return // The sole verified checkpoint for this episode has finished.
	}
	c, a := w.verifiedCandidate, proofs[0].access
	if s.seriesContinue != nil || w.state != "in_progress" || c == nil ||
		!source.playable || source.sourceState != mediascan.ReferenceAvailable || source.sourceFileID != a.SourceFileID ||
		source.bindingID != a.BindingID || source.proofEpoch != a.Binding.ProofEpoch || !episode.CurrentParent {
		discard()
		return
	}
	s.seriesContinue = &catalogSeriesContinueProof{seriesID, episode, catalogDetailContinueProof{*c, proofs[0]}}
}

// Run after the ordinary source, scope and snapshot revalidation of this
// existing GET. The structural row and playback observation are from that same
// catalog revision. Rechecking independence and current progress reads only
// that one binding and checkpoint: it never opens a media file or a lease.
func (v *catalogView) verifiedSeriesDetailContinue(ctx context.Context, library *medialibrary.Library, card *catalogCard) *catalogSeriesDetailContinue {
	p := v.seriesContinue
	if ctx.Err() != nil || p == nil || card == nil || v.queryRevision == nil || library.OwnerUserID != v.d.user.ID ||
		card.StructureKind != "series" || card.EffectiveWatchState != "in_progress" || card.Availability != "available" {
		return nil
	}
	e, a, c := p.episode, p.proof.timeline.access, p.proof.checkpoint
	if p.seriesID != card.Ref.ItemID || a.ViewerUserID != v.d.user.ID || a.LibraryID != library.ID || a.LibraryID != card.Ref.LibraryID ||
		a.ItemID != e.EpisodeID || e.EpisodeID == "" || e.SeasonID == "" || e.OrderID == "" || e.OrderRevision < 1 ||
		e.SeasonNumber < 0 || e.EpisodeNumber < 1 || c.Completed || c.UpdatedAt() <= 0 || c.PositionMs <= 0 ||
		c.DurationMs == nil || c.PositionMs >= *c.DurationMs || !c.Matches(&a, p.proof.timeline.stamp) {
		return nil
	}
	mapping, err := v.d.store.MediaLibrary.GetStructureFileMapping(ctx, a.ViewerUserID, a.LibraryID, a.ItemID, a.VariantID, a.BindingID, a.Binding.ProofEpoch)
	if err != nil || mapping.Role != "single" || !mapping.IndependentStart || mapping.SourceFileID != a.SourceFileID ||
		len(mapping.CoveredEpisodeIDs) != 1 || mapping.CoveredEpisodeIDs[0] != e.EpisodeID {
		return nil
	}
	revision := c.Revision()
	if current, err := v.d.store.MediaLibrary.ContinueCurrent(ctx, &a, p.proof.timeline.stamp, revision); err != nil || !current {
		return nil
	}
	if v.verifyQueryRevision(ctx) != nil {
		return nil
	}

	return &catalogSeriesDetailContinue{
		SeriesID: p.seriesID, SeasonID: e.SeasonID, EpisodeID: e.EpisodeID, OrderID: e.OrderID, OrderRevision: e.OrderRevision,
		SeasonNumber: e.SeasonNumber, EpisodeNumber: e.EpisodeNumber,
		catalogDetailContinue: catalogDetailContinue{
			Variant: catalogDetailContinueVariant{
				ItemID: a.ItemID, EditionID: a.EditionID, VariantID: a.VariantID, BindingID: a.BindingID, SourceFileID: a.SourceFileID,
				DisplayName:  fmt.Sprintf("第 %d 季第 %d 集", e.SeasonNumber, e.EpisodeNumber),
				FileRevision: a.FileRevision, IdentityEpoch: a.IdentityEpoch, MappingRevision: a.MappingRevision, Availability: "available",
			},
			Revision: revision, PositionMs: c.PositionMs, DurationMs: c.DurationMs,
		},
	}
}
