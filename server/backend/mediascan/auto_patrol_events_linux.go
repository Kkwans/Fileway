//go:build linux

package mediascan

import (
	"bytes"
	"encoding/binary"
	"errors"
	"os"
	"strconv"

	"golang.org/x/sys/unix"
)

const maxPatrolWatches = 4096

type linuxPatrolEvents struct {
	fd      int
	watches map[int]struct{}
	seen    map[int]struct{}
	broken  bool
}

func newPatrolEvents() patrolEvents {
	fd, err := unix.InotifyInit1(unix.IN_CLOEXEC | unix.IN_NONBLOCK)
	if err != nil {
		return nil
	}
	return &linuxPatrolEvents{fd: fd, watches: make(map[int]struct{}), seen: make(map[int]struct{})}
}

func (w *linuxPatrolEvents) begin() { clear(w.seen) }

func (w *linuxPatrolEvents) add(dir *os.File) {
	if w.broken || len(w.seen) >= maxPatrolWatches {
		return
	}
	const mask = unix.IN_ONLYDIR | unix.IN_CLOSE_WRITE | unix.IN_CREATE | unix.IN_DELETE |
		unix.IN_MOVED_FROM | unix.IN_MOVED_TO | unix.IN_DELETE_SELF | unix.IN_MOVE_SELF | unix.IN_UNMOUNT
	// Bind the watch to the directory already opened under owner authority.
	// Do not resolve the original workspace path again or retain the file.
	wd, err := unix.InotifyAddWatch(w.fd, "/proc/self/fd/"+strconv.FormatUint(uint64(dir.Fd()), 10), mask)
	if err != nil {
		return
	}
	if _, known := w.watches[wd]; !known && len(w.watches) >= maxPatrolWatches {
		_, _ = unix.InotifyRmWatch(w.fd, uint32(wd))
		return
	}
	w.watches[wd] = struct{}{}
	w.seen[wd] = struct{}{}
}

func (w *linuxPatrolEvents) finish() {
	for wd := range w.watches {
		if _, seen := w.seen[wd]; !seen {
			_, _ = unix.InotifyRmWatch(w.fd, uint32(wd))
			delete(w.watches, wd)
		}
	}
}

func (w *linuxPatrolEvents) close() { _ = unix.Close(w.fd) }

func (w *linuxPatrolEvents) changed() bool {
	if w.broken {
		return false
	}
	changed := false
	var buffer [8192]byte
	for range 8 {
		n, err := unix.Read(w.fd, buffer[:])
		if errors.Is(err, unix.EINTR) {
			continue
		}
		if errors.Is(err, unix.EAGAIN) {
			break
		}
		if err != nil || n == 0 {
			w.broken = true
			return true
		}
		data := buffer[:n]
		for len(data) >= unix.SizeofInotifyEvent {
			wd := int(int32(binary.NativeEndian.Uint32(data[0:4])))
			mask := binary.NativeEndian.Uint32(data[4:8])
			length := int(binary.NativeEndian.Uint32(data[12:16]))
			data = data[unix.SizeofInotifyEvent:]
			if length < 0 || length > len(data) {
				return true
			}
			if mask&unix.IN_IGNORED != 0 {
				delete(w.watches, wd)
				delete(w.seen, wd)
			} else if mask&(unix.IN_Q_OVERFLOW|unix.IN_UNMOUNT|unix.IN_DELETE_SELF|unix.IN_MOVE_SELF|unix.IN_ISDIR) != 0 {
				changed = true
			} else if mask&(unix.IN_CLOSE_WRITE|unix.IN_DELETE|unix.IN_MOVED_FROM|unix.IN_MOVED_TO) != 0 &&
				isPatrolMediaName(string(bytes.TrimRight(data[:length], "\x00"))) {
				changed = true
			}
			data = data[length:]
		}
	}
	return changed
}
