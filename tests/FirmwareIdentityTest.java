package com.e900v22f.suite;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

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
        return "ro.e900v22f.build=" + number + "\nro.e900v22f.channel=" + OtaPreflight.CHANNEL
                + "\nro.e900v22f.recovery=" + OtaPreflight.RECOVERY + "\n";
    }
    private static void write(Path p, String s) throws IOException {
        Files.write(p, s.getBytes(StandardCharsets.US_ASCII));
    }
    private static void trust(Path path, byte[] pem, boolean extra) throws IOException {
        try (OutputStream file = Files.newOutputStream(path); ZipOutputStream z = new ZipOutputStream(file)) {
            z.putNextEntry(new ZipEntry("ota.x509.pem"));
            z.write(pem);
            if (extra) z.putNextEntry(new ZipEntry("other.pem"));
        }
    }
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("e900-firmware"), props = root.resolve("build.prop");
        Path marker = root.resolve(FirmwareIdentity.MARKER), store = root.resolve("etc/otacerts.zip");
        Path apk = root.resolve(FirmwareIdentity.PRELOAD);
        try {
            Files.createDirectories(marker.getParent());
            Files.createDirectories(apk.getParent());
            reject(() -> FirmwareIdentity.read(root.toFile()));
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
                    identity("2100000001"), good + "otro=1\n", good + good, good.replace(OtaPreflight.CHANNEL, "unknown"),
                    good.replace(OtaPreflight.RECOVERY, "other"), good + new String(new char[512])}) {
                write(marker, bad);
                reject(() -> FirmwareIdentity.read(root.toFile()));
            }
            byte[] pem = Files.readAllBytes(Paths.get("signing/ota.x509.pem"));
            trust(store, pem, false);
            FirmwareIdentity.verifyTrust(store.toFile());
            checks++;
            trust(store, pem, true);
            reject(() -> FirmwareIdentity.verifyTrust(store.toFile()));
            trust(store, new byte[]{1}, false);
            reject(() -> FirmwareIdentity.verifyTrust(store.toFile()));
            trust(store, new byte[4097], false);
            reject(() -> FirmwareIdentity.verifyTrust(store.toFile()));
            if (args.length > 0) for (int i = 0; i < 2; i++) {
                Files.deleteIfExists(marker);
                Files.deleteIfExists(props);
                Files.copy(Paths.get(args[i]), apk, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                expect(16 + i, FirmwareIdentity.read(root.toFile()));
            }
        } finally {
            for (Path file : new Path[]{apk, apk.getParent(), apk.getParent().getParent(), store,
                    marker, marker.getParent(), props, root}) Files.deleteIfExists(file);
        }
        System.out.println("Firmware identification and trust checks passed: " + checks);
    }
}
