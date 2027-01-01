// Package main implements the non-A/B Recovery API v3 for fh8188-south-v1.
// The updater receives a verified ZIP from Recovery. No shell or Edify program
// is accepted. The file names, geometry and destinations are compile-time data.
package main

import (
	"archive/zip"
	"bytes"
	"crypto"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/pem"
	"fmt"
	"io"
	"regexp"
	"strconv"
	"strings"
)

var recoveryHash = "unconfigured"

const (
	systemSize   = 805306368
	vendorSize   = 239673344
	maxPackage   = 1024 << 20
	bootHash     = "4bc4bf6e684bd83b6274db25015c2ae8c70f7f9d69afa33f796556a5685b3c09"
	certHash     = "5064ab1c9e30775ec60b0d879619f3270b657ca0b7cdb826400f45363ca33232"
	fingerprint  = "S905L3S/p291_iptv/p291_iptv:9/PPR1/11.356350.01:userdebug/test-keys"
	channel      = "fh8188-south-v1"
	meta         = "META-INF/com/android/metadata"
	cert         = "META-INF/com/android/otacert"
	binary       = "META-INF/com/google/android/update-binary"
	compat       = "compatibility.zip"
)

func packageHeader() string {
	return "ota-type=BLOCK\nota-required-cache=0\npre-device=p291_iptv\npost-build=" + fingerprint +
		"\npost-build-incremental=11.356350.01\npost-sdk-level=28\npost-security-patch-level=2018-08-05\npost-timestamp=1717055604\n" +
		"suite-channel=" + channel + "\nsuite-mode=full-keep-data\nsuite-boot-sha256=" + bootHash + "\nsuite-recovery-sha256=" + recoveryHash + "\n"
}

var digestPattern = regexp.MustCompile("^[0-9a-f]{64}$")

type image struct {
	entry  *zip.File
	size   int64
	digest string
}

type release struct {
	build          int
	system, vendor image
}

func invalid(s string) error  { return fmt.Errorf("E900: %s", s) }
func hash(data []byte) string { return fmt.Sprintf("%x", sha256.Sum256(data)) }

func readEntry(f *zip.File) ([]byte, error) {
	stream, err := f.Open()
	if err != nil {
		return nil, err
	}
	defer stream.Close()
	data, err := io.ReadAll(io.LimitReader(stream, int64(f.UncompressedSize64)+1))
	if err != nil || uint64(len(data)) != f.UncompressedSize64 {
		return nil, invalid("invalid control file")
	}
	return data, nil
}

func verifyMetadata(data, sig, certificate []byte) error {
	if hash(certificate) != certHash {
		return invalid("unknown release certificate")
	}
	block, rest := pem.Decode(certificate)
	if block == nil || len(bytes.TrimSpace(rest)) != 0 || block.Type != "CERTIFICATE" {
		return invalid("invalid certificate")
	}
	x, err := x509.ParseCertificate(block.Bytes)
	if err != nil {
		return err
	}
	key, ok := x.PublicKey.(*rsa.PublicKey)
	if !ok {
		return invalid("wrong signing key type")
	}
	digest := sha256.Sum256(data)
	return rsa.VerifyPKCS1v15(key, crypto.SHA256, digest[:], sig)
}

func parseBuild(raw string) (int, error) {
	v, err := strconv.Atoi(raw)
	// The unmodified South Recovery shipped only in USB builds 28 and 29.
	if err != nil || v < 14 || v == 28 || v == 29 || v > 2100000000 || strconv.Itoa(v) != raw {
		return 0, invalid("invalid build")
	}
	return v, nil
}

func fields(raw []byte) (int, map[string]string, error) {
	header := packageHeader()
	text := string(raw)
	if !strings.HasPrefix(text, header) {
		return 0, nil, invalid("unsupported channel, boot or recovery")
	}
	lines := strings.Split(strings.TrimPrefix(text, header), "\n")
	if len(lines) != 6 || lines[5] != "" || !strings.HasPrefix(lines[0], "suite-build=") {
		return 0, nil, invalid("invalid metadata")
	}
	build, err := parseBuild(strings.TrimPrefix(lines[0], "suite-build="))
	if err != nil {
		return 0, nil, err
	}
	digests := make(map[string]string)
	for i, name := range []string{"updater", "vintf", "system", "vendor"} {
		prefix := "suite-" + name + "-sha256="
		d := strings.TrimPrefix(lines[i+1], prefix)
		if lines[i+1] != prefix+d || !digestPattern.MatchString(d) {
			return 0, nil, invalid("invalid digest")
		}
		digests[name] = d
	}
	return build, digests, nil
}

func inspect(r io.ReaderAt, size int64) (release, error) {
	var empty release
	if size <= 0 || size > maxPackage {
		return empty, invalid("invalid OTA size")
	}
	z, err := zip.NewReader(r, size)
	if err != nil {
		return empty, err
	}
	limits := map[string]uint64{meta: 4096, meta + ".sig": 256, cert: 4096, binary: 8 << 20, compat: 256 << 10, "system.img": systemSize, "vendor.img": vendorSize}
	if len(z.File) != len(limits) {
		return empty, invalid("unexpected OTA entries")
	}
	files := make(map[string]*zip.File)
	for _, entry := range z.File {
		limit := limits[entry.Name]
		raw := strings.HasSuffix(entry.Name, ".img")
		if limit == 0 || files[entry.Name] != nil || entry.UncompressedSize64 == 0 || entry.UncompressedSize64 > limit || entry.Flags&1 != 0 ||
			(raw && (entry.Method != zip.Deflate || entry.UncompressedSize64 != limit)) || (!raw && entry.Method != zip.Store) {
			return empty, invalid("invalid or duplicate package member")
		}
		files[entry.Name] = entry
	}
	control := make(map[string][]byte)
	for _, name := range []string{meta, meta + ".sig", cert, binary, compat} {
		control[name], err = readEntry(files[name])
		if err != nil {
			return empty, err
		}
	}
	if err = verifyMetadata(control[meta], control[meta+".sig"], control[cert]); err != nil {
		return empty, err
	}
	build, digests, err := fields(control[meta])
	if err != nil {
		return empty, err
	}
	if hash(control[binary]) != digests["updater"] || hash(control[compat]) != digests["vintf"] {
		return empty, invalid("control data mismatch")
	}
	return release{build, image{files["system.img"], systemSize, digests["system"]}, image{files["vendor.img"], vendorSize, digests["vendor"]}}, nil
}

// stream verifies ZIP CRC, exact expanded byte count and SHA-256. It runs on
// BOTH payloads before the first write, then again while writing each one.
func (im image) stream(w io.Writer) error {
	in, err := im.entry.Open()
	if err != nil {
		return err
	}
	defer in.Close()
	h := sha256.New()
	n, err := io.CopyBuffer(io.MultiWriter(h, w), io.LimitReader(in, im.size), make([]byte, 256<<10))
	if err != nil {
		return err
	}
	var one [1]byte
	k, last := in.Read(one[:])
	if k != 0 || last != io.EOF || n != im.size || fmt.Sprintf("%x", h.Sum(nil)) != im.digest {
		return invalid("partition payload mismatch")
	}
	return nil
}

func verifyBytes(r io.Reader, size int64, digest string) error {
	h := sha256.New()
	n, err := io.CopyN(h, r, size)
	if err != nil || n != size || fmt.Sprintf("%x", h.Sum(nil)) != digest {
		return invalid("readback digest mismatch")
	}
	return nil
}

type partition interface {
	io.ReadWriteSeeker
	Sync() error
}

func (im image) install(out partition) error {
	if _, err := out.Seek(0, io.SeekStart); err != nil {
		return err
	}
	if err := im.stream(out); err != nil {
		return err
	}
	if err := out.Sync(); err != nil {
		return err
	}
	if _, err := out.Seek(0, io.SeekStart); err != nil {
		return err
	}
	return verifyBytes(out, im.size, im.digest)
}

func (pkg release) apply(system, vendor partition, status func(string)) error {
	status("Checking system and vendor before any write")
	if err := pkg.system.stream(io.Discard); err != nil {
		return err
	}
	if err := pkg.vendor.stream(io.Discard); err != nil {
		return err
	}
	status("Writing and checking vendor")
	if err := pkg.vendor.install(vendor); err != nil {
		return err
	}
	status("Writing and checking system")
	return pkg.system.install(system)
}
