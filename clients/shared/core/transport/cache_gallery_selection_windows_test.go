package transport

import (
	"bytes"
	"context"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestGalleryTicketLifetimeAndCancellation(t *testing.T) {
	for _, mode := range []string{"expired", "canceled", "receipt", "evicted", "already-linked"} {
		t.Run(mode, func(t *testing.T) {
			b := managedR021Broker(t, CacheConfig{Directory: t.TempDir(), Managed: true, Hours: 24, MaxBytes: 8192})
			owner, group := cacheHash("account"), cacheHash("album")
			png := []byte("\x89PNG\r\n\x1a\nsample")
			if err := b.cache.writeChunk(t.Context(), cacheHash(owner)+"/"+group, galleryChunkMarker+cacheHash("version")+"-0", png); err != nil {
				t.Fatal(err)
			}
			rows, err := b.CacheGalleryList(t.Context(), owner)
			if err != nil || len(rows.Items) != 1 {
				t.Fatal("missing test preview")
			}
			row := rows.Items[0]
			path := filepath.Join(b.cache.config.Directory, cacheHash(owner), row.ID)
			if mode == "already-linked" {
				if err := os.Link(path, path+".link"); err != nil {
					t.Fatal(err)
				}
				if _, err := b.CacheGalleryRead(t.Context(), owner, row.ID); err == nil {
					t.Fatal("legacy gallery read accepted a shared file")
				}
				if _, err := b.InspectCacheImage(t.Context(), owner, row.ID); err == nil {
					t.Fatal("a shared file was read as a private thumbnail")
				}
				managedR021Contents(t, path, png)
				return
			}
			observed, err := b.InspectCacheImage(t.Context(), owner, row.ID)
			if err != nil {
				t.Fatal(err)
			}
			ticket := observed.Ticket
			want := "unknown"
			switch mode {
			case "expired":
				b.cache.gallery[ticket].issued = time.Now().Add(-16 * time.Minute)
				want = "changed"
			case "canceled":
				cancelled, cancel := context.WithCancel(t.Context())
				cancel()
				if _, err := b.CacheImageRemoval(cancelled, owner, ticket, false); err == nil {
					t.Fatal("cancellation ignored")
				}
				want = "canceled"
			case "receipt":
				if got, err := b.CacheImageRemoval(t.Context(), owner, ticket, false); got != "removed" || err != nil {
					t.Fatalf("first removal: %v, %v", got, err)
				}
				b.cache.gallery[ticket].issued = time.Now().Add(-16 * time.Minute)
				managedR021File(t, path, png)
				want = "removed"
			case "evicted":
				delete(b.cache.gallery, ticket)
			}
			for _, readOnly := range []bool{false, true, false} {
				if got, err := b.CacheImageRemoval(t.Context(), owner, ticket, readOnly); got != want || err != nil {
					t.Fatalf("read-only=%v: got %q %v, want %q", readOnly, got, err, want)
				}
				managedR021Contents(t, path, png)
			}
		})
	}
}

func TestGalleryRemoval(t *testing.T) {
	for _, mode := range []string{"normal", "regenerated", "overwritten", "link", "active", "canceled"} {
		t.Run(mode, func(t *testing.T) {
			ctx := context.Background()
			b := managedR021Broker(t, CacheConfig{Directory: t.TempDir(), Managed: true, Hours: 24, MaxBytes: 8192})
			owner, other := cacheHash("first"), cacheHash("other")
			group := cacheHash(owner) + "/" + cacheHash("group")
			if mode == "active" {
				_, value := managedR021Lease(t, b, "https://example.invalid", owner)
				group = managedR021LookupLease(t, b, value).cacheGroup()
			}
			png := []byte("\x89PNG\r\n\x1a\nfixture")
			for _, g := range []string{group, cacheHash(other) + "/" + cacheHash("group")} {
				for _, prefix := range []string{"", galleryChunkMarker} {
					if err := b.cache.writeChunk(ctx, g, prefix+cacheHash("version")+"-0", png); err != nil {
						t.Fatal(err)
					}
				}
			}
			page, err := b.CacheGalleryList(ctx, owner)
			if err != nil || len(page.Items) != 1 {
				t.Fatal("missing preview")
			}
			row := page.Items[0]
			item, err := b.InspectCacheImage(ctx, owner, row.ID)
			if err != nil || item.Ticket == "" || !bytes.Equal(item.Data, png) {
				t.Fatalf("preview error %v", err)
			}
			path := filepath.Join(b.cache.config.Directory, cacheHash(owner), row.ID)
			check := func(account, want string, observe bool) {
				t.Helper()
				if got, err := b.CacheImageRemoval(ctx, account, item.Ticket, observe); err != nil || got != want {
					t.Fatalf("result=%s err=%v want=%s", got, err, want)
				}
			}
			check(other, "unknown", false)
			check(owner, "unknown", true)
			managedR021Contents(t, path, png)
			want := "protected"
			switch mode {
			case "normal":
				check(owner, "removed", false)
				managedR021Absent(t, path)
				managedR021Contents(t, filepath.Join(b.cache.config.Directory, cacheHash(other), row.ID), png)
				managedR021Contents(t, strings.Replace(path, "fileway-chunk-preview-", "fileway-chunk-", 1), png)
				if b.cache.bytes != 3*int64(len(png)) {
					t.Fatal("wrong accounting")
				}
				managedR021File(t, path, png)
				check(owner, "removed", true)
				want = "removed"
			case "regenerated", "overwritten":
				want = "changed"
				if mode == "regenerated" {
					if err := os.Rename(path, path+".old"); err != nil {
						t.Fatal(err)
					}
				} else {
					png[len(png)-1] = 'X'
				}
				if err := os.WriteFile(path, png, 0600); err != nil {
					t.Fatal(err)
				}
				if err := os.Chtimes(path, row.Used, row.Used); err != nil {
					t.Fatal(err)
				}
			case "link":
				if err := os.Link(path, path+".link"); err != nil {
					t.Fatal(err)
				}
			case "canceled":
				cancelled, cancel := context.WithCancel(ctx)
				cancel()
				if _, err := b.CacheImageRemoval(cancelled, owner, item.Ticket, false); err == nil {
					t.Fatal("cancellation ignored")
				}
				managedR021Contents(t, path, png)
				return
			}
			check(owner, want, false)
			managedR021Contents(t, path, png)
		})
	}
}

func TestGalleryInspectionRejectsNonPreviewPathsAndBadOwners(t *testing.T) {
	ctx := context.Background()
	b := managedR021Broker(t, CacheConfig{Directory: t.TempDir(), Managed: true, Hours: 24, MaxBytes: 8192})
	group, owner := cacheHash("group"), cacheHash("owner")
	name := "fileway-chunk-preview-" + cacheHash("candidate") + "-0-8"
	for _, id := range []string{"", group + "/../" + name, group + "\\" + name, group + "/" + name + ".old", group + "/fileway-chunk-" + cacheHash("raw") + "-0-8", group + "/fileway-partial-1"} {
		if _, err := b.InspectCacheImage(ctx, owner, id); err == nil {
			t.Fatal("invalid path accepted")
		}
	}
	managedR021File(t, filepath.Join(b.cache.config.Directory, cacheHash(owner), group, name), []byte("not-a-pg"))
	if _, err := b.InspectCacheImage(ctx, owner, group+"/"+name); err == nil {
		t.Fatal("not an image")
	}
	if _, err := b.InspectCacheImage(ctx, "", group+"/"+name); err == nil {
		t.Fatal("missing owner")
	}
}
