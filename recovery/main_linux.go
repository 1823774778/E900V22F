//go:build linux

package main

import (
	"fmt"
	"io"
	"os"
	"strconv"
	"strings"
	"syscall"
)

const (
	systemPath = "/dev/block/system"
	vendorPath = "/dev/block/vendor"
	mapFile    = "/cache/recovery/block.map"
)

func openBlock(path string, mode int, expected int64) (*os.File, int64, error) {
	fd, err := os.OpenFile(path, mode, 0)
	if err != nil {
		return nil, 0, err
	}
	info, err := fd.Stat()
	if err != nil || info.Mode().Type() != os.ModeDevice {
		fd.Close()
		return nil, 0, invalid("not a block device")
	}
	size, err := fd.Seek(0, io.SeekEnd)
	if err != nil || size <= 0 || (expected != 0 && size != expected) {
		fd.Close()
		return nil, 0, invalid("wrong partition geometry for " + path)
	}
	if _, err = fd.Seek(0, io.SeekStart); err != nil {
		fd.Close()
		return nil, 0, err
	}
	return fd, size, nil
}

func checkBlock(path string, size int64, digest string) error {
	fd, _, err := openBlock(path, os.O_RDONLY, size)
	if err != nil {
		return err
	}
	defer fd.Close()
	return verifyBytes(fd, size, digest)
}

func checkSource(target int) error {
	props, err := os.ReadFile("/prop.default")
	if err != nil || property(props, "ro.e900v22f.recovery") != channel || property(props, "ro.product.device") != "p291_iptv" {
		return invalid("this package requires the fh8188-south-v1 recovery")
	}
	if target < 41 || !digestPattern.MatchString(recoveryHash) {
		return invalid("invalid South target")
	}
	if err = checkBlock("/dev/block/boot", 16<<20, bootHash); err != nil {
		return invalid("boot mismatch")
	}
	if err = checkBlock("/dev/block/recovery", 24<<20, recoveryHash); err != nil {
		return invalid("recovery mismatch")
	}
	mounts, err := os.ReadFile("/proc/mounts")
	if err != nil {
		return err
	}
	for _, line := range strings.Split(string(mounts), "\n") {
		f := strings.Fields(line)
		if len(f) >= 2 && (f[0] == systemPath || f[0] == vendorPath || f[1] == "/system" || f[1] == "/vendor") {
			return invalid("target is mounted")
		}
	}
	// Inspect the installed ROM before opening either destination for writing.
	if err = syscall.Mount(systemPath, "/system", "ext4", syscall.MS_RDONLY|syscall.MS_NODEV|syscall.MS_NOSUID|syscall.MS_NOEXEC, "noload"); err != nil {
		return err
	}
	source, readErr := os.ReadFile("/system/build.prop")
	if err = syscall.Unmount("/system", 0); err != nil {
		return err
	}
	if readErr != nil {
		return readErr
	}
	if current, err := parseBuild(property(source, "ro.e900v22f.build")); err != nil || current < 41 {
		return invalid("USB migration required")
	}
	return eligible(source, target)
}

func run(path string, status func(string)) error {
	var reader io.ReaderAt
	var size int64
	if path == "@"+mapFile {
		data, capacity, err := openBlock("/dev/block/data", os.O_RDONLY, 0)
		if err != nil {
			return err
		}
		defer data.Close()
		file, err := os.Open(mapFile)
		if err != nil {
			return err
		}
		defer file.Close()
		mapped, err := parseMap(file, data, capacity)
		if err != nil {
			return err
		}
		reader, size = mapped, mapped.size
	} else {
		if !strings.HasPrefix(path, "/") || strings.HasPrefix(path, "/dev/") {
			return invalid("expected a regular ZIP or Android block map")
		}
		file, err := os.Open(path)
		if err != nil {
			return err
		}
		defer file.Close()
		info, err := file.Stat()
		if err != nil || !info.Mode().IsRegular() {
			return invalid("invalid OTA file")
		}
		reader, size = file, info.Size()
	}
	pkg, err := inspect(reader, size)
	if err != nil {
		return err
	}
	if err = checkSource(pkg.build); err != nil {
		return err
	}
	// O_EXCL additionally rejects mounted/in-use block devices, including aliases.
	system, _, err := openBlock(systemPath, os.O_RDWR|syscall.O_EXCL, systemSize)
	if err != nil {
		return err
	}
	defer system.Close()
	// The vendor filesystem occupies 58514 blocks of a 256 MiB partition.
	vendor, _, err := openBlock(vendorPath, os.O_RDWR|syscall.O_EXCL, 256<<20)
	if err != nil {
		return err
	}
	defer vendor.Close()
	return pkg.apply(system, vendor, status)
}

func main() {
	if (len(os.Args) != 4 && len(os.Args) != 5) || os.Args[1] != "3" || (len(os.Args) == 5 && os.Args[4] != "retry") || os.Geteuid() != 0 {
		os.Exit(2)
	}
	fd, err := strconv.Atoi(os.Args[2])
	if err != nil || fd < 3 {
		os.Exit(2)
	}
	out := os.NewFile(uintptr(fd), "recovery-status")
	if out == nil {
		os.Exit(2)
	}
	step := 0
	status := func(msg string) {
		fmt.Fprintf(out, "ui_print %s\nui_print\n", msg)
		step++
		fmt.Fprintf(out, "set_progress %.2f\n", min(float64(step)*0.2, 1.0))
	}
	fmt.Fprintln(out, "progress 1.0 0")
	status("E900V22F / 8188 - verifying the installed firmware")
	if err = run(os.Args[3], status); err != nil {
		fmt.Fprintf(out, "ui_print Update stopped: %s\nui_print\n", err)
		os.Exit(1)
	}
	status("Update verified. User data was not formatted.")
}
