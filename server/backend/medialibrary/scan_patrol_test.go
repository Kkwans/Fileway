package medialibrary

import (
	"crypto/sha256"
	"errors"
	"testing"
)

func TestPatrolRetriesObservationAfterManualScanReleasesBinding(t *testing.T) {
	store := openTestStore(t)
	library := createLibrary(t, store, 7, "Movies")
	binding := createBoundSource(t, store, library)
	coord, err := store.AcquireScanCoordinator(t.Context())
	if err != nil {
		t.Fatal(err)
	}
	defer coord.Close()
	manual, err := coord.EnqueueScanByBindingID(t.Context(), 7, library.ID, binding.ID, binding.Revision, "manual", 1)
	if err != nil {
		t.Fatal(err)
	}
	fingerprint := sha256.Sum256([]byte("new file"))
	patrol := func(expected bool, wantErr error) {
		t.Helper()
		queued, err := coord.EnqueuePatrolScan(t.Context(), 7, binding.Ref(), 1, fingerprint)
		if !errors.Is(err, wantErr) || queued != expected {
			t.Fatalf("patrol queued=%t, want %t, err=%v, want %v", queued, expected, err, wantErr)
		}
	}
	patrol(false, ErrScanActive)
	if _, err := coord.CancelScanWithOperation(t.Context(), 7, manual.ID, manual.Generation, "cancel-manual"); err != nil {
		t.Fatal(err)
	}
	patrol(true, nil)
	patrol(false, nil)
}
