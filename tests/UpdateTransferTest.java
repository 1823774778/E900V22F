package com.e900v22f.suite;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;

/** No network unless --live is specified for a post-publish smoke test. */
final class UpdateTransferTest {
    interface Task { void run() throws Exception; }
    static int checks;
    static void check(boolean ok) { checks++; if (!ok) throw new AssertionError("check " + checks); }
    static void reject(Task task) throws Exception {
        try { task.run(); throw new AssertionError("accepted invalid input"); }
        catch (IOException expected) { checks++; }
    }
    public static void main(String[] args) throws Exception {
        check(UpdateManifest.matches("fh8188-v1", OtaPreflight.FINGERPRINT, "p291_iptv", 28, 14));
        for (int number : new int[]{27, 28, 29, 30, 31}) {
            check(UpdateManifest.matches("fh8188-v1", OtaPreflight.FINGERPRINT, "p291_iptv", 28, number)
                    == (number != 28 && number != 29));
        }
        check(!UpdateManifest.matches("fh8188", OtaPreflight.FINGERPRINT, "p291_iptv", 28, 14));
        check(!UpdateManifest.matches("fh8188-v1", OtaPreflight.FINGERPRINT, "other", 28, 14));
        check(!UpdateManifest.matches("fh8188-v1", OtaPreflight.FINGERPRINT, "p291_iptv", 29, 14));
        check(!UpdateManifest.matches("fh8188-v1", "other", "p291_iptv", 28, 14));
        check(!UpdateManifest.matches("fh8188-v1", OtaPreflight.FINGERPRINT, "p291_iptv", 28, 13));
        for (String s : new String[]{"14.0", "014", "-15", "15 ", "2147483648", "1000000000000", "", null})
            reject(() -> OtaPreflight.decimal(s, "test"));
        String source = UpdateManifest.RELEASES + "latest/download/latest.json";
        check(UpdateTransfer.trusted(new URL(source)));
        check(UpdateTransfer.trusted(new URL("https://release-assets.githubusercontent.com/path?arg=1")));
        for (String url : new String[]{source.replace("https", "http"), source.replace("github.com", "github.com.invalid"),
                source + "#fragment", source.replace("github.com", "example.com@github.com"), source.replace("E900V22F", "other"),
                source.replace("github.com", "github.com:4433"), source + "/../x", source + "%2f"})
            check(!UpdateTransfer.trusted(new URL(url)));
        check(UpdateTransfer.start(200, 2, 5, null, 5) == 0);
        check(UpdateTransfer.start(206, 2, 5, "bytes 2-4/5", 3) == 2);
        check(UpdateTransfer.start(206, 2, 5, "bytes 2-4/5", -1) == 2);
        reject(() -> UpdateTransfer.start(206, 2, 5, "bytes 1-4/5", 4));
        reject(() -> UpdateTransfer.start(206, 2, 5, "bytes 2-4/6", 3));
        reject(() -> UpdateTransfer.start(206, 2, 5, null, 3));
        reject(() -> UpdateTransfer.start(200, 2, 5, null, 3));
        reject(() -> UpdateTransfer.start(416, 2, 5, null, 5));
        reject(() -> UpdateTransfer.read(new ByteArrayInputStream(new byte[32]), 31));
        UpdateTransfer t = new UpdateTransfer();
        File cache = File.createTempFile("e900", ".zip");
        try {
            UpdateTransfer.Progress progress = (n, total) -> check(n >= 0 && n <= total);
            byte[] data = {1, 2, 3, 4, 5};
            reject(() -> t.receive(new ByteArrayInputStream(data, 0, 2), cache, 0, 5, progress));
            check(cache.length() == 2);
            t.receive(new ByteArrayInputStream(data, 2, 3), cache, 2, 5, progress);
            check(Arrays.equals(data, Files.readAllBytes(cache.toPath())));
            reject(() -> t.receive(new ByteArrayInputStream(data), cache, 2, 7, progress));
            reject(() -> t.receive(new ByteArrayInputStream(data), cache, 0, 4, progress));
            t.receive(new ByteArrayInputStream(data), cache, 0, 5, progress);
            check(Arrays.equals(data, Files.readAllBytes(cache.toPath())));
            t.cancel();
            reject(t::check);
        } finally { Files.deleteIfExists(cache.toPath()); }
        UpdateProxyTest.run();
        System.out.println("Transfer, proxy fallback, matching and cancellation checks: " + checks);
        if (args.length > 0 && "--live".equals(args[0])) {
            UpdateTransfer online = new UpdateTransfer(false);
            online.onRoute(proxy -> System.out.println(proxy ? "gh-proxy.com" : "GitHub direct"));
            UpdateManifest found = online.listing(Files.readAllBytes(Paths.get("app/src/main/assets/ota/release-public.der"))).signed;
            check(found.build == Long.parseLong(args[1]));
            System.out.println("GitHub signed release #" + found.build + " " + found.sha256);
            if (args.length == 3) {
                File dest = new File(args[2]);
                online.download(found, dest, (n, total) -> {}, (n, total) -> {});
                online.verify(dest, found);
                long sourceBuild = found.build == 30 ? 27 : found.build - 1;
                check(OtaPreflight.inspect(dest, sourceBuild, found.build, true) == found.build);
                System.out.println("Verified public download via the app transfer code");
            }
        }
    }
}
