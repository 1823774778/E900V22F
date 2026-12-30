package com.e900v22f.suite;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Objects;
import java.util.Queue;

import static com.e900v22f.suite.UpdateTransferTest.check;
import static com.e900v22f.suite.UpdateTransferTest.reject;

/** Drive the production updater offline with a signed test feed and scripted HTTP responses. */
final class UpdateProxyTest {
    private static final String PROXY = "https://gh-proxy.com/";
    private static final String INDEX = UpdateManifest.RELEASES + "latest/download/latest.json";
    private static final String PACKAGE = UpdateManifest.RELEASES + "download/suite-build-19/E900V22F-Suite-OTA.zip";
    private static final String ASSET = PROXY + "https://release-assets.githubusercontent.com/"
            + "github-production-release-asset/1511598002/abc-123?download=1";
    private static final byte[] PAYLOAD = {1, 2, 3, 4, 5}, BAD = {1, 2, 3, 4, 6}, EMPTY = {};
    private static final UpdateTransfer.Progress PROGRESS = (n, total) -> check(n >= 0 && n <= total && total == 5);

    private static final class Reply extends HttpURLConnection {
        final byte[] body;
        String range, location, type, requested;
        long length;
        boolean disconnected;
        Reply(String url, int code, byte[] body) throws IOException {
            super(new URL(url));
            responseCode = code;
            this.body = body;
            length = body.length;
        }
        @Override public void connect() {}
        @Override public void disconnect() { disconnected = true; }
        @Override public boolean usingProxy() { return false; }
        @Override public int getResponseCode() throws IOException {
            check(!getInstanceFollowRedirects() && !getUseCaches());
            check("identity".equals(getRequestProperty("Accept-Encoding")));
            check(Objects.equals(requested, getRequestProperty("Range")));
            if (responseCode == -1) throw new SocketTimeoutException();
            return responseCode;
        }
        @Override public String getHeaderField(String name) {
            return "Content-Range".equals(name) ? range : "Location".equals(name) ? location : null;
        }
        @Override public long getContentLengthLong() { return length; }
        @Override public String getContentType() { return type; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(body); }
    }

    private static final class Script implements UpdateTransfer.Connections {
        final Queue<Reply> replies = new ArrayDeque<>();
        Reply last;
        Reply add(String url, int code, byte[] body) throws IOException {
            Reply reply = new Reply(url, code, body);
            replies.add(reply);
            return reply;
        }
        @Override public HttpURLConnection open(URL url) {
            check(last == null || last.disconnected);
            last = replies.remove();
            check(last.getURL().toString().equals(url.toString()));
            return last;
        }
        void done() { check(replies.isEmpty() && (last == null || last.disconnected)); }
    }

    static void run() throws Exception {
        for (String link : new String[]{PROXY + INDEX, PROXY + INDEX + ".sig", PROXY + PACKAGE, ASSET})
            check(UpdateTransfer.trusted(new URL(link)));
        for (String link : new String[]{PROXY + PROXY + INDEX, PROXY + "https://example.org/",
                PROXY + PACKAGE.replace("E900V22F/", "other/"), PROXY + PACKAGE + ".exe",
                PROXY + INDEX + "?url=other", PROXY + INDEX + "#fragment", PROXY + INDEX.replace("https:", "http:"),
                ASSET.replace("1511598002", "1"), ASSET.replace(".com/", ".com.invalid/"),
                ASSET.replace("abc-123", "%2fother"), ASSET.replace("abc-123", "../other"),
                PROXY.replace("https:", "http:") + INDEX, PROXY.replace(".com/", ".com:8080/") + INDEX})
            check(!UpdateTransfer.trusted(new URL(link)));

        // The test signing identity is ephemeral. No project signing key is used by these tests.
        KeyPairGenerator keys = KeyPairGenerator.getInstance("RSA");
        keys.initialize(3072);
        KeyPair pair = keys.generateKeyPair();
        byte[] publicKey = pair.getPublic().getEncoded();
        String channel = OtaPreflight.CHANNEL;
        JSONObject target = new JSONObject().put("channel", channel).put("device", OtaPreflight.DEVICE)
                .put("sdk", 28).put("fingerprint", OtaPreflight.FINGERPRINT).put("bootSha256", OtaPreflight.BOOT)
                .put("recoverySha256", OtaPreflight.RECOVERY).put("mode", "full-keep-data")
                .put("file", "E900V22F-Suite-OTA.zip").put("size", PAYLOAD.length).put("notes", "test")
                .put("sha256", OtaPreflight.hex(MessageDigest.getInstance("SHA-256").digest(PAYLOAD)));
        byte[] doc = new JSONObject().put("schema", 1).put("repo", UpdateManifest.REPOSITORY).put("build", 19)
                .put("tag", "suite-build-19").put("suiteVersion", "1.4.1").put("commit", OtaPreflight.BOOT.substring(0, 40))
                .put("channels", new JSONObject().put(channel, target)).toString().getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(pair.getPrivate());
        signer.update(doc);
        byte[] signature = signer.sign();
        Script http = new Script();
        UpdateTransfer accelerated = new UpdateTransfer(true, http);
        UpdateTransfer direct = new UpdateTransfer(false, http);
        String reportUrl = UpdateManifest.RELEASES + "latest/download/boot-contract.json";
        JSONObject report = new JSONObject().put("channel", channel).put("recovery_sha256", OtaPreflight.RECOVERY)
                .put("online_ota", false).put("build", 23);
        http.add(PROXY + reportUrl, 200, report.toString().getBytes(StandardCharsets.UTF_8));
        UpdateTransfer.Listing usb = accelerated.listing(publicKey);
        check(usb.build == 23 && usb.signed == null);
        http.done();
        report.put("online_ota", true).put("build", 19);
        http.add(reportUrl, 200, report.toString().getBytes(StandardCharsets.UTF_8));
        reject(() -> direct.listing(publicKey));
        report.put("build", 25);
        String feed = UpdateManifest.RELEASES + "download/ota-build-25/latest.json";
        check(UpdateTransfer.trusted(new URL(PROXY + feed)));
        check(UpdateTransfer.trusted(new URL(PROXY + feed + ".sig")));
        http.add(reportUrl, 200, report.toString().getBytes(StandardCharsets.UTF_8));
        http.add(feed, 200, doc);
        http.add(feed + ".sig", 200, signature);
        reject(() -> direct.listing(publicKey));
        byte[] future = new JSONObject(new String(doc, StandardCharsets.UTF_8)).put("build", 25)
                .put("tag", "ota-build-25").toString().getBytes(StandardCharsets.UTF_8);
        signer.update(future);
        http.add(PROXY + reportUrl, 503, EMPTY);
        http.add(reportUrl, 200, report.toString().getBytes(StandardCharsets.UTF_8));
        http.add(feed, 200, future);
        http.add(feed + ".sig", 200, signer.sign());
        UpdateManifest offered = accelerated.listing(publicKey).signed;
        check(offered.build == 25 && offered.url.equals(PACKAGE.replace("suite-build-19", "ota-build-25")));
        check(UpdateTransfer.trusted(new URL(PROXY + offered.url)));
        http.done();
        http.add(PROXY + INDEX, 302, EMPTY).location = ASSET;
        http.add(ASSET, 200, doc);
        http.add(PROXY + INDEX + ".sig", 200, signature);
        UpdateManifest release = accelerated.latest(publicKey, channel);
        check(release.url.equals(PACKAGE));
        http.done();
        // A mismatched cached pair must be discarded and re-read in its entirety.
        http.add(PROXY + INDEX, 200, doc);
        http.add(PROXY + INDEX + ".sig", 200, new byte[384]);
        http.add(INDEX, 200, doc);
        http.add(INDEX + ".sig", 200, signature);
        check(accelerated.latest(publicKey, channel).build == 19);
        http.done();
        http.add(PROXY + INDEX, -1, EMPTY);
        http.add(INDEX, 200, doc);
        http.add(INDEX + ".sig", 200, signature);
        check(accelerated.latest(publicKey, channel).build == 19);
        http.done();
        http.add(INDEX, 302, EMPTY).location = PROXY + INDEX;
        reject(() -> direct.latest(publicKey, channel));
        http.done();
        http.add(PROXY + INDEX, 302, EMPTY).location = "https://example.org/not-a-release";
        http.add(INDEX, 503, EMPTY);
        reject(() -> accelerated.latest(publicKey, channel));
        http.done();

        File file = File.createTempFile("e900-route", ".zip");
        try {
            http.add(PROXY + PACKAGE, 200, PAYLOAD);
            accelerated.download(release, file, PROGRESS, PROGRESS);
            check(Arrays.equals(PAYLOAD, Files.readAllBytes(file.toPath())));
            accelerated.download(release, file, PROGRESS, PROGRESS); // Cached file, no new request.
            http.done();
            for (int code : new int[]{-1, 404, 429, 503, 200}) {
                Files.write(file.toPath(), EMPTY);
                http.add(PROXY + PACKAGE, code, BAD).type = "text/html; charset=utf-8";
                http.add(PACKAGE, 200, PAYLOAD);
                accelerated.download(release, file, PROGRESS, PROGRESS);
                http.done();
            }
            // The proxy disconnects mid-file, ignores Range, or reports a different byte range.
            byte[] first = {1, 2}, rest = {3, 4, 5};
            for (int code : new int[]{0, 200, 206, 416}) {
                Files.write(file.toPath(), code == 0 ? EMPTY : first);
                if (code == 0) http.add(PROXY + PACKAGE, 200, first).length = 5;
                else {
                    Reply proxy = http.add(PROXY + PACKAGE, code, PAYLOAD);
                    proxy.requested = "bytes=2-";
                    proxy.range = "bytes 1-4/5";
                }
                Reply resumed = http.add(PACKAGE, 206, rest);
                resumed.range = "bytes 2-4/5";
                resumed.requested = "bytes=2-";
                accelerated.download(release, file, PROGRESS, PROGRESS);
                check(Arrays.equals(PAYLOAD, Files.readAllBytes(file.toPath())));
                http.done();
            }
            Files.write(file.toPath(), first);
            Reply via = http.add(PROXY + PACKAGE, 206, rest);
            via.requested = "bytes=2-";
            via.range = "bytes 2-4/5";
            accelerated.download(release, file, PROGRESS, PROGRESS);
            http.done();
            Files.write(file.toPath(), EMPTY);
            http.add(PROXY + PACKAGE, 200, BAD);
            http.add(PACKAGE, 200, PAYLOAD);
            accelerated.download(release, file, PROGRESS, PROGRESS);
            http.done();
            Files.write(file.toPath(), EMPTY);
            http.add(PROXY + PACKAGE, 200, BAD);
            http.add(PACKAGE, 200, BAD);
            reject(() -> accelerated.download(release, file, PROGRESS, PROGRESS));
            check(!file.exists());
            http.done();
            http.add(PACKAGE, 200, PAYLOAD);
            direct.download(release, file, PROGRESS, PROGRESS);
            http.done();
            Files.write(file.toPath(), EMPTY);
            http.add(PROXY + PACKAGE, 200, first).length = 5;
            reject(() -> accelerated.download(release, file, (n, total) -> {
                if (n == 2) accelerated.cancel();
            }, PROGRESS));
            check(Arrays.equals(Files.readAllBytes(file.toPath()), first));
            reject(() -> accelerated.latest(publicKey, channel));
            http.done();
        } finally { Files.deleteIfExists(file.toPath()); }
    }
}
