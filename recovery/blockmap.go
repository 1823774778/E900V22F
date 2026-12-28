package main

import (
	"bufio"
	"fmt"
	"io"
	"sort"
)

// Android 9 uncrypt maps a ZIP in /data into device block ranges. The first
// line is checked, never used as an arbitrary path. Logical ranges can be in
// a different order from physical ones and the last block can be partial.
type extent struct{ begin, end, device int64 }
type blockMap struct {
	data   io.ReaderAt
	size   int64
	pieces []extent
}

func parseMap(src io.Reader, device io.ReaderAt, capacity int64) (*blockMap, error) {
	scanner := bufio.NewScanner(src)
	if !scanner.Scan() || scanner.Text() != "/dev/block/data" {
		return nil, invalid("unexpected source partition")
	}
	var size, block, count int64
	if !scanner.Scan() {
		return nil, invalid("no map header")
	}
	if _, err := fmt.Sscanf(scanner.Text(), "%d %d", &size, &block); err != nil || size <= 0 || size > maxPackage || block != 4096 || scanner.Text() != fmt.Sprintf("%d %d", size, block) {
		return nil, invalid("bad block map header")
	}
	blocks := (size + block - 1) / block
	if !scanner.Scan() {
		return nil, invalid("no extent count")
	}
	if _, err := fmt.Sscanf(scanner.Text(), "%d", &count); err != nil || count < 1 || count > blocks || scanner.Text() != fmt.Sprint(count) {
		return nil, invalid("bad extent count")
	}
	m := &blockMap{data: device, size: size, pieces: make([]extent, 0, count)}
	var logical int64
	for i := int64(0); i < count; i++ {
		if !scanner.Scan() {
			return nil, invalid("truncated map")
		}
		var first, last int64
		if _, err := fmt.Sscanf(scanner.Text(), "%d %d", &first, &last); err != nil || scanner.Text() != fmt.Sprintf("%d %d", first, last) || first < 0 || last <= first || last > capacity/block || last-first > blocks-logical {
			return nil, invalid("bad physical range")
		}
		m.pieces = append(m.pieces, extent{logical * block, (logical + last - first) * block, first * block})
		logical += last - first
	}
	if scanner.Scan() || scanner.Err() != nil || logical != blocks {
		return nil, invalid("invalid map length")
	}
	sorted := append([]extent(nil), m.pieces...)
	sort.Slice(sorted, func(i, j int) bool { return sorted[i].device < sorted[j].device })
	for i := 1; i < len(sorted); i++ {
		prev := sorted[i-1]
		if prev.device+(prev.end-prev.begin) > sorted[i].device {
			return nil, invalid("overlapping data extents")
		}
	}
	return m, nil
}

func (m *blockMap) ReadAt(p []byte, off int64) (int, error) {
	if off < 0 {
		return 0, invalid("negative offset")
	}
	i := sort.Search(len(m.pieces), func(i int) bool { return m.pieces[i].end > off })
	n := 0
	for len(p) > 0 && off < m.size && i < len(m.pieces) {
		e := m.pieces[i]
		available := min(int64(len(p)), m.size-off, e.end-off)
		got, err := m.data.ReadAt(p[:available], e.device+(off-e.begin))
		n += got
		if err != nil {
			return n, err
		}
		if int64(got) != available {
			return n, io.ErrUnexpectedEOF
		}
		off += available
		p = p[got:]
		i++
	}
	if len(p) > 0 {
		return n, io.EOF
	}
	return n, nil
}
