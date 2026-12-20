//go:build !windows

package transport

import (
	"context"
	"os"
)

// Legacy read-only clients keep the previous per-platform contract.
func privateGalleryFile(*os.File) bool { return true }

// No other bridge exposes this operation. Do not downgrade deletion by handle
// to an unguarded pathname unlink on platforms without this implementation.
func removeInspectedPreview(context.Context, *os.Root, string, *galleryObservation) string {
	return "protected"
}
