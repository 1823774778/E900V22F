package com.e900v22f.suite;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Exercise the same Android preflight against the exact ZIP and feed published by CI. */
final class OtaPreflightTest {
    private interface Check { void test() throws Exception; }
    private static void reject(Check action) throws Exception {
        try { action.test(); throw new AssertionError("accepted invalid package"); }
        catch (IOException | java.security.GeneralSecurityException expected) { }
    }
    public static void main(String[] args) throws Exception {
        Path dist = Paths.get(args[0]);
        long build = Long.parseLong(args[1]);
        byte[] doc = Files.readAllBytes(dist.resolve("latest.json"));
        byte[] signature = Files.readAllBytes(dist.resolve("latest.json.sig"));
        byte[] key = Files.readAllBytes(Paths.get("app/src/main/assets/ota/release-public.der"));
        UpdateManifest target = UpdateManifest.verify(doc, signature, key, OtaPreflight.CHANNEL);
        File file = dist.resolve("E900V22F-Suite-OTA.zip").toFile();
        if (target.build != build || !target.url.equals(UpdateManifest.RELEASES + (build >= 25 ? "download/ota-build-" : "download/suite-build-") + build + "/" + file.getName()))
            throw new AssertionError("wrong URL or build");
        UpdateTransfer transfer = new UpdateTransfer();
        transfer.verify(file, target);
        long source = build >= 30 ? 27 : build - 1;
        if (OtaPreflight.inspect(file, source, build, true) != build) throw new AssertionError("target build");
        if (build >= 30) {
            reject(() -> OtaPreflight.inspect(file, 28, build, false));
            reject(() -> OtaPreflight.inspect(file, 29, build, false));
        }
        reject(() -> OtaPreflight.inspect(file, build, build, false));
        reject(() -> OtaPreflight.inspect(file, build+1, 0, false));
        reject(() -> OtaPreflight.inspect(file, source, build+1, false));
        reject(() -> OtaPreflight.inspect(file, 0, build, false));
        reject(() -> UpdateManifest.verify(doc, signature, key, "unknown"));
        doc[0] ^= 1;
        reject(() -> UpdateManifest.verify(doc, signature, key, OtaPreflight.CHANNEL));
        doc[0] ^= 1;
        signature[0] ^= 1;
        reject(() -> UpdateManifest.verify(doc, signature, key, OtaPreflight.CHANNEL));
        reject(() -> UpdateManifest.verify(doc, new byte[0], key, OtaPreflight.CHANNEL));
        // Mutate a private copy of the signed control file. Never touch the release.
        Path bad = Files.createTempFile("e900-ota-test", ".zip");
        try {
            Files.copy(file.toPath(), bad, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            try (RandomAccessFile copy = new RandomAccessFile(bad.toFile(), "rw")) {
                byte[] find = ("suite-build="+build+"\n").getBytes("US-ASCII");
                byte[] header = new byte[9 * 1024 * 1024];
                copy.readFully(header);
                int pos = new String(header, "ISO-8859-1").indexOf(new String(find, "US-ASCII"));
                if (pos < 0) throw new AssertionError("missing metadata");
                copy.seek(pos + find.length - 2);
                copy.writeByte(find[find.length - 2] == '8' ? '9' : '8');
            }
            reject(() -> OtaPreflight.inspect(bad.toFile(), source, 0, false));
            reject(() -> transfer.verify(bad.toFile(), target));
        } finally { Files.deleteIfExists(bad); }
        System.out.println("Verified Android feed, package, payloads, forward upgrade and tamper rejection for #" + build);
    }
}
