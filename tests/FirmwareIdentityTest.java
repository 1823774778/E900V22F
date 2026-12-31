package com.e900v22f.suite;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Upgrade in /data, immutable identity in /system. No Android or root permissions required. */
final class FirmwareIdentityTest {
    private static int checks;
    private interface Run { void run() throws Exception; }
    private static void reject(Run action) throws Exception {
        try { action.run(); throw new AssertionError("unexpected firmware accepted"); }
        catch (IOException expected) { checks++; }
    }
    private static void expect(long expected, long actual) {
        if (actual != expected) throw new AssertionError("expected " + expected + " got " + actual);
        checks++;
    }
    private static String identity(String number) {
        return "ro.e900v22f.build=" + number + "\nro.e900v22f.channel=" + "fh8188-v1"
                + "\nro.e900v22f.recovery=" + "84deec9059f1d322107acbfa575516d3c865340f34310bd037dff3bbe7eb6c9e" + "\n";
    }
    private static void write(Path p, String s) throws IOException {
        Files.write(p, s.getBytes(StandardCharsets.US_ASCII));
    }
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("e900-firmware"), props = root.resolve("build.prop");
        Path marker = root.resolve(FirmwareIdentity.MARKER);
        Path apk = root.resolve(FirmwareIdentity.PRELOAD);
        try {
            Files.createDirectories(marker.getParent());
            Files.createDirectories(apk.getParent());
            reject(() -> FirmwareIdentity.read(root.toFile()));
            String south = identity("28").replace("fh8188-v1","fh8188-south-usb")
                    .replace("84deec9059f1d322107acbfa575516d3c865340f34310bd037dff3bbe7eb6c9e",
                            "e94aca7059bb9b8db78cd37b555fa5583a124ad0127512d87b0b87928bceb847");
            write(marker,south);
            expect(28,FirmwareIdentity.read(root.toFile()));
            write(marker,south.replace("fh8188-south-usb","fh8188-v1"));
            reject(() -> FirmwareIdentity.read(root.toFile()));
            write(marker, south.replace("build=28", "build=29"));
            expect(29, FirmwareIdentity.read(root.toFile()));
            write(marker, south.replace("build=28", "build=30"));
            reject(() -> FirmwareIdentity.read(root.toFile()));
            for (String number : new String[]{"28", "29"}) {
                write(marker, identity(number));
                reject(() -> FirmwareIdentity.read(root.toFile()));
            }
            write(marker, identity("30"));
            expect(30, FirmwareIdentity.read(root.toFile()));
            Files.delete(marker);
            write(apk, "a different preload");
            reject(() -> FirmwareIdentity.read(root.toFile()));
            expect(16, FirmwareIdentity.legacy("5d037070c59c3033e7a4fad170dc507a2662ba22332779a842ae0407fe9d7ba2"));
            expect(17, FirmwareIdentity.legacy("9afec3a0d5609dbce627cd612f1635f0f80d9128158be765f285fd9a524a3e46"));
            reject(() -> FirmwareIdentity.legacy("5d037070c59c3033e7a4fad170dc507a2662ba22332779a842ae0407fe9d7ba3"));
            write(props, "# original\nro.build.version.sdk=28\n" + identity("16"));
            expect(16, FirmwareIdentity.read(root.toFile()));
            write(props, identity("17") + "ro.e900v22f.build=18\n");
            reject(() -> FirmwareIdentity.read(root.toFile()));
            Files.delete(props);
            write(marker, identity("18"));
            expect(18, FirmwareIdentity.read(root.toFile()));
            // Corrupt public metadata must never trigger a permissive legacy fallback.
            write(props, identity("16"));
            String good = identity("18");
            for (String bad : new String[]{"", "ro.e900v22f.build=18\n", identity("018"), identity("13"),
                    identity("2100000001"), good + "otro=1\n", good + good, good.replace("fh8188-v1", "unknown"),
                    good.replace("84deec9059f1d322107acbfa575516d3c865340f34310bd037dff3bbe7eb6c9e", "other"), good + new String(new char[512])}) {
                write(marker, bad);
                reject(() -> FirmwareIdentity.read(root.toFile()));
            }
            if (args.length > 0) for (int i = 0; i < 2; i++) {
                Files.deleteIfExists(marker);
                Files.deleteIfExists(props);
                Files.copy(Paths.get(args[i]), apk, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                expect(16 + i, FirmwareIdentity.read(root.toFile()));
            }
        } finally {
            for (Path file : new Path[]{apk, apk.getParent(), apk.getParent().getParent(),
                    marker, marker.getParent(), props, root}) Files.deleteIfExists(file);
        }
        System.out.println("Firmware identification checks passed: " + checks);
    }
}
