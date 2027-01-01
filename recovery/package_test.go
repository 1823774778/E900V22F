package main

import (
	"archive/zip"
	"bytes"
	"crypto/sha256"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestBlockMap(t *testing.T) {
	raw := append(bytes.Repeat([]byte{'a'}, 4096), bytes.Repeat([]byte{'b'}, 4096)...)
	device := bytes.NewReader(raw)
	good := "/dev/block/data\n4099 4096\n2\n1 2\n0 1\n"
	m, err := parseMap(strings.NewReader(good), device, int64(len(raw)))
	if err != nil {
		t.Fatal(err)
	}
	buf := make([]byte, 7)
	if n, err := m.ReadAt(buf, 4094); n != 5 || err != io.EOF || string(buf[:5]) != "bbaaa" {
		t.Fatalf("invalid cross-extent read: %q, %d, %v", buf, n, err)
	}
	if n, err := m.ReadAt(buf, 0); n != 7 || err != nil || string(buf) != "bbbbbbb" {
		t.Fatal("random read")
	}
	if n, err := m.ReadAt(buf, 4099); n != 0 || err != io.EOF {
		t.Fatal("read past last byte")
	}
	if _, err := m.ReadAt(buf, -1); err == nil {
		t.Fatal("negative read")
	}
	for _, replace := range [][2]string{{"/data", "/vendor"}, {"4099", "0"}, {"4099", "1073741825"}, {"4096", "512"}, {"\n2\n", "\n1\n"}, {"1 2", "0 1"}, {"0 1", "-1 0"}, {"1 2", "2 3"}, {"0 1\n", ""}, {"1 2", "1 2 3"}} {
		if _, err := parseMap(strings.NewReader(strings.Replace(good, replace[0], replace[1], 1)), device, 8192); err == nil {
			t.Error("accepted invalid map", replace)
		}
	}
}

func sourceProps(build int) []byte {
	return []byte(fmt.Sprintf("ro.product.device=p291_iptv\nro.build.version.sdk=28\nro.build.fingerprint=%s\nro.e900v22f.channel=%s\nro.e900v22f.recovery=%s\nro.e900v22f.build=%d\n", fingerprint, channel, recoveryHash, build))
}

func TestForwardOnly(t *testing.T) {
	for _, n := range []int{28, 29} {
		if eligible(sourceProps(n), 30) == nil {
			t.Fatal("accepted USB-only source", n)
		}
	}
	if eligible(sourceProps(27), 30) != nil || eligible(sourceProps(30), 31) != nil {
		t.Fatal("rejected compatible OTA upgrade")
	}
	base := sourceProps(14)
	if err := eligible(base, 15); err != nil {
		t.Fatal(err)
	}
	for _, bad := range []int{0, 13, 14, 2100000001} {
		if eligible(base, bad) == nil {
			t.Error("unsafe target", bad)
		}
	}
	for _, old := range []string{channel, fingerprint, "p291_iptv", "sdk=28", recoveryHash, "build=14"} {
		if eligible(bytes.Replace(base, []byte(old), []byte("wrong"), 1), 15) == nil {
			t.Error("accepted wrong", old)
		}
	}
	if eligible(append(base, base...), 15) == nil {
		t.Fatal("duplicate source identity")
	}
	for _, bad := range []string{"+15", "014", "-10", "0", "2100000001", "15 ", "999999999999999"} {
		if _, err := parseBuild(bad); err == nil {
			t.Error("bad build", bad)
		}
	}
	raw := packageHeader() + "suite-build=15\n"
	for _, field := range []string{"updater", "vintf", "system", "vendor"} {
		raw += "suite-" + field + "-sha256=" + hash([]byte(field)) + "\n"
	}
	if n, _, err := fields([]byte(raw)); n != 15 || err != nil {
		t.Fatal(err)
	}
	for _, bad := range []string{raw + "wipe=true\n", strings.TrimSpace(raw), strings.Replace(raw, channel, "other", 1), strings.Replace(raw, "vendor", "system", 1), strings.Replace(raw, bootHash, "x", 1)} {
		if _, _, err := fields([]byte(bad)); err == nil {
			t.Error("accepted wrong metadata")
		}
	}
}

func tempFile(t *testing.T, name string) *os.File {
	t.Helper()
	f, err := os.Create(filepath.Join(t.TempDir(), name))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { f.Close() })
	return f
}

func fixture(t *testing.T) release {
	var buf bytes.Buffer
	zw := zip.NewWriter(&buf)
	for _, name := range []string{"system", "vendor"} {
		w, err := zw.Create(name + ".img")
		if err != nil {
			t.Fatal(err)
		}
		if _, err = io.WriteString(w, name); err != nil {
			t.Fatal(err)
		}
	}
	if err := zw.Close(); err != nil {
		t.Fatal(err)
	}
	reader := bytes.NewReader(buf.Bytes())
	if _, err := inspect(reader, int64(buf.Len())); err == nil {
		t.Fatal("unsigned partial ZIP")
	}
	zr, err := zip.NewReader(reader, int64(buf.Len()))
	if err != nil {
		t.Fatal(err)
	}
	return release{15, image{zr.File[0], 6, hash([]byte("system"))}, image{zr.File[1], 6, hash([]byte("vendor"))}}
}

func TestVerifyBothBeforeWrite(t *testing.T) {
	system, vendor := tempFile(t, "system"), tempFile(t, "vendor")
	onStatus := func(string) {}
	for i := 0; i < 4; i++ {
		pkg := fixture(t)
		switch i {
		case 0:
			pkg.system.size--
		case 1:
			pkg.vendor.digest = pkg.system.digest
		case 2:
			pkg.vendor.size++
		case 3:
			pkg.system.digest = "wrong"
		}
		if pkg.apply(system, vendor, onStatus) == nil {
			t.Error("corrupt payload accepted")
		}
		for _, f := range []*os.File{system, vendor} {
			if stat, err := f.Stat(); err != nil || stat.Size() != 0 {
				t.Fatal("modified partition before verification")
			}
		}
	}
	if err := fixture(t).apply(system, vendor, onStatus); err != nil {
		t.Fatal(err)
	}
	for _, f := range []*os.File{system, vendor} {
		content, err := os.ReadFile(f.Name())
		if err != nil || string(content) != filepath.Base(f.Name()) {
			t.Fatal("wrong destination")
		}
	}
	if verifyBytes(strings.NewReader("damage"), 6, hash([]byte("system"))) == nil {
		t.Fatal("readback error ignored")
	}
}

// Place the package in reversed physical extents with unrelated user data
// before, between and after them. Only the read-only handle reaches the updater.
func mappedUserData(t *testing.T, ota *os.File, size int64) (*blockMap, func() string) {
	t.Helper()
	must := func(err error) {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
	}
	const block, gap = int64(4096), int64(256)
	total := (size + block - 1) / block
	split := total / 3
	high := 2*gap + total - split
	length := (total + 3*gap) * block
	disk := tempFile(t, "userdata.raw")
	sample := bytes.Repeat([]byte("user-data-sample"), int(gap*block/16))
	for _, offset := range []int64{0, (high - gap) * block, length - gap*block} {
		_, err := disk.WriteAt(sample, offset)
		must(err)
	}
	_, err := disk.Seek(high*block, io.SeekStart)
	must(err)
	_, err = io.CopyN(disk, ota, split*block)
	must(err)
	_, err = disk.Seek(gap*block, io.SeekStart)
	must(err)
	_, err = io.CopyN(disk, ota, size-split*block)
	must(err)
	must(disk.Close())
	data, err := os.Open(disk.Name())
	must(err)
	t.Cleanup(func() { data.Close() })
	digest := func() string {
		h := sha256.New()
		n, err := io.Copy(h, io.NewSectionReader(data, 0, length+1))
		must(err)
		if n != length {
			t.Fatal("unexpected data partition length")
		}
		return fmt.Sprintf("%x", h.Sum(nil))
	}
	input := fmt.Sprintf("/dev/block/data\n%d 4096\n2\n%d %d\n%d %d\n", size, high, high+split, gap, gap+total-split)
	mapped, err := parseMap(strings.NewReader(input), data, length)
	must(err)
	return mapped, digest
}

// Reuse the real release in CI, including the Android block-map code. Test files
// live in a fresh temporary directory. No real block device is opened by tests.
func TestSignedRelease(t *testing.T) {
	if id := os.Getenv("SOUTH_HASH"); id != "" {
		if !digestPattern.MatchString(id) { t.Fatal("bad South Recovery digest") }
		old := recoveryHash
		recoveryHash = id
		t.Cleanup(func() { recoveryHash = old })
	}
	path := os.Getenv("E900_TEST_OTA")
	if path == "" {
		t.Skip("set E900_TEST_OTA to a signed package")
	}
	f, err := os.Open(path)
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil || !st.Mode().IsRegular() {
		t.Fatal("expected regular file")
	}
	m, dataDigest := mappedUserData(t, f, st.Size())
	before := dataDigest()
	pkg, err := inspect(m, m.size)
	if err != nil {
		t.Fatal(err)
	}
	previous := pkg.build - 1
	if pkg.build == 30 {
		previous = 27
	}
	source := sourceProps(previous)
	if path := os.Getenv("E900_TEST_SOURCE_PROPS"); path != "" {
		source, err = os.ReadFile(path)
		if err != nil {
			t.Fatal(err)
		}
	}
	if err = eligible(source, pkg.build); err != nil {
		t.Fatal(err)
	}
	if eligible(sourceProps(pkg.build), pkg.build) == nil {
		t.Fatal("reinstalled same release")
	}
	system, vendor := tempFile(t, "system.raw"), tempFile(t, "vendor.raw")
	if err = pkg.apply(system, vendor, func(s string) { t.Log(s) }); err != nil {
		t.Fatal(err)
	}
	if after := dataDigest(); after != before {
		t.Fatalf("userdata changed (%s -> %s)", before, after)
	}
	t.Logf("build %s -> %d, simulated userdata SHA-256 unchanged: %s", property(source, "ro.e900v22f.build"), pkg.build, before)
	for f, size := range map[*os.File]int64{system: systemSize, vendor: vendorSize} {
		info, err := f.Stat()
		if err != nil || info.Size() != size {
			t.Fatal("short write")
		}
	}
}
