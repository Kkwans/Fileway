package fbhttp

import (
	"context"

	"github.com/Kkwans/nas-file-browser/backend/medialibrary"
)

type catalogDetailContinueProof struct {
	checkpoint medialibrary.ContinueCandidate
	timeline   catalogWatchProof
}

// No paths or private verification fields are part of the detail response.
type catalogDetailContinueVariant struct {
	ItemID          string `json:"itemId"`
	EditionID       string `json:"editionId"`
	VariantID       string `json:"variantId"`
	BindingID       string `json:"bindingId"`
	SourceFileID    string `json:"sourceFileId"`
	DisplayName     string `json:"displayName"`
	FileRevision    int64  `json:"fileRevision"`
	IdentityEpoch   int64  `json:"identityEpoch"`
	MappingRevision int64  `json:"mappingRevision"`
	WeakIdentity    bool   `json:"weakIdentity"`
	Availability    string `json:"availability"`
}

type catalogDetailContinue struct {
	Variant    catalogDetailContinueVariant `json:"variant"`
	Revision   string                       `json:"revision"`
	PositionMs int64                        `json:"positionMs"`
	DurationMs *int64                       `json:"durationMs"`
}

// Only call after the item handler finishes its normal native source and
// catalog snapshot revalidation. Reuse that read: this does not open a file,
// reconstruct the card, create a lease, or transfer a playback session.
func (v *catalogView) verifiedDetailContinue(ctx context.Context, library *medialibrary.Library, card *catalogCard) *catalogDetailContinue {
	p := v.detailContinue
	if ctx.Err() != nil || p == nil || card == nil || library.OwnerUserID != v.d.user.ID ||
		(card.StructureKind != "movie" && card.StructureKind != "video") || !card.CanActions["play"] ||
		card.Availability != "available" || card.EffectiveWatchState != "in_progress" {
		return nil
	}
	a, c := p.timeline.access, p.checkpoint
	if a.ViewerUserID != v.d.user.ID || a.LibraryID != library.ID || a.LibraryID != card.Ref.LibraryID ||
		a.ItemID != card.Ref.ItemID || !c.Matches(&a, p.timeline.stamp) || c.Completed || c.PositionMs <= 0 ||
		c.DurationMs != nil && c.PositionMs > *c.DurationMs {
		return nil
	}
	revision := c.Revision()
	if current, err := v.d.store.MediaLibrary.ContinueCurrent(ctx, &a, p.timeline.stamp, revision); err != nil || !current {
		return nil
	}
	// Check the same request-time catalog revision after the SQLite check
	// too, so a new or changed candidate cannot silently replace this proof.
	if v.queryRevision == nil || v.verifyQueryRevision(ctx) != nil {
		return nil
	}
	return &catalogDetailContinue{
		Variant: catalogDetailContinueVariant{
			ItemID: a.ItemID, EditionID: a.EditionID, VariantID: a.VariantID,
			BindingID: a.BindingID, SourceFileID: a.SourceFileID,
			DisplayName: card.Title, FileRevision: a.FileRevision, IdentityEpoch: a.IdentityEpoch,
			MappingRevision: a.MappingRevision, Availability: "available",
		},
		Revision: revision, PositionMs: c.PositionMs, DurationMs: c.DurationMs,
	}
}
