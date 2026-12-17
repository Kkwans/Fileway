package transport

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"
)

// An unused observation is never permission for an indefinitely delayed write.
// Completed receipts remain readable until evicted, irrespective of this limit.
const galleryObservationTTL = 15 * time.Minute

// A ticket is local to one live managed pool, owner and exact preview. It
// carries no file name or path, and cannot be re-used to remove a replacement.
type GalleryObservation struct {
	Data   []byte `json:"data"`
	Ticket string `json:"ticket"`
}

type galleryObservation struct {
	owner, group, name string
	info               os.FileInfo
	digest             [sha256.Size]byte
	issued             time.Time
	result             string
}

// The caller holds the same broker -> cache lock order as lease cleanup.
// Pin each directory separately, so a symlink cannot redirect us to a sibling owner.
func (c *mediaCache) galleryGroup(owner, group string) (*os.Root, error) {
	if !c.config.Managed || !cacheHex(owner) || !cacheHex(group) {
		return nil, errGalleryUnavailable
	}
	root, err := os.Lstat(c.config.Directory)
	if err != nil || !root.IsDir() || root.Mode()&os.ModeSymlink != 0 {
		return nil, errGalleryUnavailable
	}
	dir, err := os.OpenRoot(c.config.Directory)
	if err != nil {
		return nil, errGalleryUnavailable
	}
	opened, err := dir.Stat(".")
	if err != nil || !os.SameFile(root, opened) {
		dir.Close()
		return nil, errGalleryUnavailable
	}
	for _, name := range []string{owner, group} {
		info, err := dir.Lstat(name)
		if err != nil || !info.IsDir() || info.Mode()&os.ModeSymlink != 0 {
			dir.Close()
			return nil, errGalleryUnavailable
		}
		child, err := dir.OpenRoot(name)
		dir.Close()
		if err != nil {
			return nil, errGalleryUnavailable
		}
		actual, err := child.Stat(".")
		if err != nil || !os.SameFile(info, actual) {
			child.Close()
			return nil, errGalleryUnavailable
		}
		dir = child
	}
	return dir, nil
}

func (b *Broker) InspectCacheImage(ctx context.Context, owner, id string) (GalleryObservation, error) {
	var empty GalleryObservation
	group, name, ok := strings.Cut(id, "/")
	size, valid := galleryFileSize(name)
	if !ok || !cacheHex(owner) || !cacheHex(group) || !valid || ctx.Err() != nil {
		return empty, errGalleryUnavailable
	}
	namespace := cacheHash(owner)
	b.mu.RLock()
	defer b.mu.RUnlock()
	c := b.cache
	if c == nil || b.closed {
		return empty, errGalleryUnavailable
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	dir, err := c.galleryGroup(namespace, group)
	if err != nil {
		return empty, err
	}
	defer dir.Close()
	info, err := dir.Lstat(name)
	if err != nil || !info.Mode().IsRegular() || info.Size() != size {
		return empty, errGalleryUnavailable
	}
	file, err := dir.Open(name)
	if err != nil {
		return empty, errGalleryUnavailable
	}
	defer file.Close()
	// File.Stat captures the identity of this handle, not a later pathname lookup.
	opened, err := file.Stat()
	if err != nil || !os.SameFile(info, opened) || !opened.Mode().IsRegular() || opened.Size() != size || !privateGalleryFile(file) {
		return empty, errGalleryUnavailable
	}
	data, err := io.ReadAll(io.LimitReader(file, size+1))
	if err != nil || int64(len(data)) != size || ctx.Err() != nil {
		return empty, errGalleryUnavailable
	}
	if media := http.DetectContentType(data); media != "image/png" && media != "image/jpeg" {
		return empty, errGalleryUnavailable
	}
	if c.gallery == nil {
		c.gallery = make(map[string]*galleryObservation)
	}
	if len(c.gallery) >= 4*galleryMaxEntries {
		var oldest string
		for key, item := range c.gallery {
			if oldest == "" || item.issued.Before(c.gallery[oldest].issued) {
				oldest = key
			}
		}
		delete(c.gallery, oldest)
	}
	ticket := rand.Text()
	c.gallery[ticket] = &galleryObservation{owner: namespace, group: group, name: name,
		info: opened, digest: sha256.Sum256(data), issued: time.Now()}
	return GalleryObservation{Data: data, Ticket: ticket}, nil
}

// CacheImageRemoval returns the original receipt on a repeat. With observeOnly
// set, a missing/evicted receipt is inconclusive and never dispatches a removal.
func (b *Broker) CacheImageRemoval(ctx context.Context, owner, ticket string, observeOnly bool) (string, error) {
	if !cacheHex(owner) || ticket == "" || len(ticket) > 128 {
		return "", errGalleryUnavailable
	}
	b.mu.RLock()
	defer b.mu.RUnlock()
	c := b.cache
	if b.closed || c == nil {
		return "", errGalleryUnavailable
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	entry := c.gallery[ticket]
	if entry == nil || entry.owner != cacheHash(owner) {
		return "unknown", nil
	}
	if entry.result != "" {
		return entry.result, nil
	}
	if observeOnly {
		return "unknown", nil
	}
	if err := ctx.Err(); err != nil {
		// Retire the ticket even if the caller misses the cancellation reply.
		entry.result = "canceled"
		return "", err
	}
	if time.Since(entry.issued) >= galleryObservationTTL {
		entry.result = "changed"
		return entry.result, nil
	}
	entry.result = "protected"
	if b.activeCacheGroupsLocked()[entry.owner+"/"+entry.group] {
		return entry.result, nil
	}
	dir, err := c.galleryGroup(entry.owner, entry.group)
	if err != nil {
		entry.result = "changed"
		return entry.result, nil
	}
	defer dir.Close()
	path := filepath.Join(c.config.Directory, entry.owner, entry.group, entry.name)
	entry.result = removeInspectedPreview(ctx, dir, path, entry)
	if entry.result == "removed" {
		c.bytes = max(0, c.bytes-entry.info.Size())
	}
	return entry.result, nil
}

func sameInspectedPreview(file *os.File, entry *galleryObservation) bool {
	info, err := file.Stat()
	if err != nil || !info.Mode().IsRegular() || !os.SameFile(entry.info, info) ||
		info.Size() != entry.info.Size() || !info.ModTime().Equal(entry.info.ModTime()) {
		return false
	}
	data, err := io.ReadAll(io.LimitReader(file, info.Size()+1))
	return err == nil && int64(len(data)) == info.Size() && sha256.Sum256(data) == entry.digest
}
