package fbhttp

import (
	"context"
	"errors"
	"testing"
	"time"
)

func TestAcquireArtworkPermitWaitsForCapacity(t *testing.T) {
	permits := make(chan struct{}, 1)
	permits <- struct{}{}
	ctx, cancel := context.WithTimeout(t.Context(), 30*time.Millisecond)
	defer cancel()
	if err := acquireArtworkPermit(ctx, permits); !errors.Is(err, context.DeadlineExceeded) {
		t.Fatalf("full artwork permits returned %v, want deadline", err)
	}
}

func TestAcquireArtworkPermitSucceedsAfterRelease(t *testing.T) {
	permits := make(chan struct{}, 1)
	permits <- struct{}{}
	ctx, cancel := context.WithTimeout(t.Context(), time.Second)
	defer cancel()
	go func() {
		time.Sleep(20 * time.Millisecond)
		<-permits
	}()
	if err := acquireArtworkPermit(ctx, permits); err != nil {
		t.Fatalf("artwork permit did not acquire after release: %v", err)
	}
}
