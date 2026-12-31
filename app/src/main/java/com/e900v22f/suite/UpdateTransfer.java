package com.e900v22f.suite;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.function.Consumer;

import javax.net.ssl.HttpsURLConnection;

import static com.e900v22f.suite.UpdateManifest.require;

/** Foreground OTA requests with bounded redirects and a single, shared, content-addressed cache. */
final class UpdateTransfer {
    interface Progress { void report(long bytes, long total); }
    interface Connections { HttpURLConnection open(URL url) throws IOException; }
    private static final String PROXY = "https://gh-proxy.com/";
    // GitHub's numeric repository ID stays the same across releases. The proxy can
    // redirect to a wrapped, temporary release-assets URL for this repository.
    private static final String ASSET_PATH = "/github-production-release-asset/1511598002/";
    private final boolean accelerated;
    private final Connections connections;
    private Consumer<Boolean> route = proxy -> {};
    private volatile boolean cancelled;
    private volatile HttpURLConnection active;

    UpdateTransfer() { this(true); }
    UpdateTransfer(boolean accelerated) {
        this(accelerated, url -> (HttpsURLConnection) url.openConnection());
    }
    UpdateTransfer(boolean accelerated, Connections connections) {
        this.accelerated = accelerated;
        this.connections = connections;
    }
    void onRoute(Consumer<Boolean> listener) { route = listener; }

    void cancel() {
        cancelled = true;
        HttpURLConnection connection = active;
        if (connection != null) new Thread(connection::disconnect, "e900-disconnect").start();
    }

    void check() throws IOException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("操作已取消");
    }

    private static boolean proxy(URL url) { return "gh-proxy.com".equalsIgnoreCase(url.getHost()); }

    static boolean trusted(URL url) {
        if (!"https".equalsIgnoreCase(url.getProtocol()) || url.getUserInfo() != null || url.getRef() != null
                || (url.getPort() != -1 && url.getPort() != 443)) return false;
        String host = url.getHost().toLowerCase(Locale.ROOT);
        String path = url.getPath();
        if (path.contains("..") || path.contains("%") || path.contains("\\")) return false;
        if (proxy(url)) {
            // Accept exactly one wrapper. Never use this as a general-purpose URL forwarder.
            String prefix = "/" + UpdateManifest.RELEASES;
            if (path.startsWith(prefix)) {
                String file = path.substring(prefix.length());
                // Only the signed feed, its signature and our versioned OTA may be requested.
                return url.getQuery() == null && (file.equals("latest/download/boot-contract.json")
                        || file.equals("latest/download/latest.json")
                        || file.equals("latest/download/latest.json.sig")
                        || file.matches("download/ota-build-[1-9][0-9]{0,9}/(latest\\.json(\\.sig)?|E900V22F-Suite-OTA\\.zip)")
                        || file.matches("download/suite-build-[1-9][0-9]{0,9}/(boot-contract\\.json|latest\\.json(\\.sig)?|E900V22F-Suite-OTA\\.zip)"));
            }
            String assets = "/https://release-assets.githubusercontent.com" + ASSET_PATH;
            return path.startsWith(assets) && path.substring(assets.length()).matches("[a-zA-Z0-9_-]{1,128}");
        }
        if ("github.com".equals(host)) return path.startsWith("/" + UpdateManifest.REPOSITORY + "/releases/");
        return "release-assets.githubusercontent.com".equals(host) || "objects.githubusercontent.com".equals(host)
                || "github-releases.githubusercontent.com".equals(host);
    }

    private void disconnect(HttpURLConnection connection) {
        active = null;
        connection.disconnect();
    }

    private HttpURLConnection open(String source, long offset, boolean viaProxy) throws IOException {
        URL url = new URL((viaProxy ? PROXY : "") + source);
        for (int hop = 0; hop <= 5; hop++) {
            check();
            boolean proxied = proxy(url);
            require(trusted(url) && (viaProxy || !proxied), "更新服务器地址不可信");
            route.accept(proxied);
            check();
            HttpURLConnection connection = connections.open(url);
            active = connection;
            try {
                connection.setConnectTimeout(proxied ? 8000 : 15000);
                connection.setReadTimeout(proxied ? 15000 : 30000);
                connection.setInstanceFollowRedirects(false);
                connection.setUseCaches(false);
                connection.setRequestProperty("User-Agent", "E900V22F-Updater/1");
                connection.setRequestProperty("Accept-Encoding", "identity");
                connection.setRequestProperty("Cache-Control", "no-cache");
                if (offset > 0) connection.setRequestProperty("Range", "bytes=" + offset + "-");
                check();
                int code = connection.getResponseCode();
                if (code == 200 || (offset > 0 && code == 206)) {
                    String encoding = connection.getContentEncoding();
                    String type = connection.getContentType();
                    require(encoding == null || "identity".equalsIgnoreCase(encoding), "下载内容编码不匹配");
                    require(type == null || !type.toLowerCase(Locale.ROOT).startsWith("text/html"), "下载地址返回了网页");
                    return connection;
                }
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = connection.getHeaderField("Location");
                    require(location != null, "下载重定向无效");
                    url = new URL(url, location);
                } else if (code == 404) throw new IOException("GitHub 暂无此版本的发布文件");
                else throw new IOException("更新服务暂不可用（HTTP " + code + "）");
            } catch (IOException | RuntimeException failed) {
                disconnect(connection);
                throw failed;
            }
            disconnect(connection);
        }
        throw new IOException("更新服务重定向次数过多");
    }

    static byte[] read(InputStream source, int limit) throws IOException {
        try (InputStream stream = source) {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int n;
            while ((n = stream.read(buffer)) != -1) {
                require(data.size() + n <= limit, "更新信息过大");
                data.write(buffer, 0, n);
            }
            return data.toByteArray();
        }
    }

    private byte[] manifestFile(String name, int limit, boolean viaProxy) throws IOException {
        HttpURLConnection conn = open(UpdateManifest.RELEASES + name, 0, viaProxy);
        try {
            require(conn.getContentLengthLong() <= limit, "发布清单过大");
            return read(conn.getInputStream(), limit);
        } finally { disconnect(conn); }
    }

    // The public build report is advisory only. Never derive a ZIP URL or checksum from it.
    static final class Listing {
        final long build;
        final UpdateManifest signed;
        Listing(long build, UpdateManifest signed) {
            this.build = build;
            this.signed = signed;
        }
    }

    private Listing listing(byte[] key, boolean viaProxy) throws Exception {
        byte[] raw = manifestFile("latest/download/boot-contract.json", UpdateManifest.MAX_MANIFEST, viaProxy);
        org.json.JSONObject report = new org.json.JSONObject(new String(raw, java.nio.charset.StandardCharsets.UTF_8));
        long number = OtaPreflight.decimal(report.get("build").toString(), "构建号");
        if (FirmwareIdentity.southUsb(number)) {
            require("fh8188-south-usb".equals(report.optString("channel"))
                    && Boolean.FALSE.equals(report.get("online_ota")), "华南构建仅支持 USB 线刷");
            return new Listing(number, null);
        }
        require(OtaPreflight.CHANNEL.equals(report.getString("channel"))
                && OtaPreflight.RECOVERY.equals(report.getString("recovery_sha256")), "固件通道不匹配");
        Object enabled = report.get("online_ota");
        if (Boolean.FALSE.equals(enabled)) return new Listing(number, null);
        require(Boolean.TRUE.equals(enabled) && number >= 25, "此版本不开放 OTA");
        UpdateManifest verified = signedRelease(key, OtaPreflight.CHANNEL, viaProxy, "download/ota-build-" + number + "/");
        require(verified.build == number, "版本信息已变化，请重新检查");
        return new Listing(number, verified);
    }

    Listing listing(byte[] key) throws Exception {
        if (accelerated) {
            try { return listing(key, true); }
            catch (IOException | java.security.GeneralSecurityException | org.json.JSONException unavailable) {
                check();
            }
        }
        return listing(key, false);
    }

    private UpdateManifest signedRelease(byte[] key, String channel, boolean viaProxy, String path) throws Exception {
        byte[] data = manifestFile(path + "latest.json", UpdateManifest.MAX_MANIFEST, viaProxy);
        byte[] signature = manifestFile(path + "latest.json.sig", UpdateManifest.SIGNATURE_SIZE, viaProxy);
        check();
        return UpdateManifest.verify(data, signature, key, channel);
    }

    UpdateManifest latest(byte[] key, String channel) throws Exception {
        if (accelerated) {
            try { return signedRelease(key, channel, true, "latest/download/"); }
            catch (IOException | java.security.GeneralSecurityException | org.json.JSONException unavailable) {
                // Retry the pair together. Never combine a cached document with another route's signature.
                check();
            }
        }
        return signedRelease(key, channel, false, "latest/download/");
    }

    static long start(int code, long offset, long size, String range, long contentLength) throws IOException {
        if (code == 200) offset = 0;  // CDN ignored Range. Never append a full response.
        else require(code == 206 && offset > 0 && offset < size &&
                ("bytes " + offset + "-" + (size - 1) + "/" + size).equals(range), "断点位置不匹配");
        require(contentLength == -1 || contentLength == size - offset, "下载长度与清单不符");
        return offset;
    }

    // Only remote failures switch routes. Local writes, space errors and cancellation
    // must not trigger another request, nor truncate a valid partial download.
    private static final class RemoteFailure extends IOException {
        RemoteFailure(IOException cause) { super(cause.getMessage(), cause); }
        RemoteFailure(String message) { super(message); }
    }

    private void fetch(UpdateManifest release, File file, Progress progress, boolean viaProxy) throws IOException {
        check();
        long offset = file.length();
        if (offset == release.size) return;
        HttpURLConnection conn = null;
        try {
            InputStream input;
            try {
                conn = open(release.url, offset, viaProxy);
                int status = conn.getResponseCode();
                if (viaProxy && offset > 0 && status == 200)
                    throw new IOException("加速线路不支持续传");
                offset = start(status, offset, release.size, conn.getHeaderField("Content-Range"),
                        conn.getContentLengthLong());
                input = conn.getInputStream();
            } catch (IOException e) {
                check();
                if (viaProxy) throw new RemoteFailure(e);
                throw e;
            }
            try (InputStream source = input) {
                require(file.getParentFile().getUsableSpace() >= release.size - file.length() + (128L << 20),
                        "内部存储不足，请清理空间后重试");
                receive(source, file, offset, release.size, progress);
            }
        } finally { if (conn != null) disconnect(conn); }
    }

    void download(UpdateManifest release, File file, Progress progress, Progress hashing) throws Exception {
        check();
        if (file.length() > release.size) require(file.delete(), "无法清理异常下载");
        boolean retryDigest = file.length() > 0;
        if (accelerated && file.length() < release.size) {
            try {
                fetch(release, file, progress, true);
                retryDigest = true;
            } catch (RemoteFailure unavailable) {
                check();
                retryDigest = file.length() > 0;
            }
        }
        if (file.length() < release.size) fetch(release, file, progress, false);
        if (matchesDigest(file, release, hashing)) return;
        // A corrupt prefix cannot be repaired with a range request. Retry once
        // from byte zero on GitHub, with the same signed size and digest.
        check();
        require(file.delete(), "无法清理异常下载");
        if (retryDigest) {
            fetch(release, file, progress, false);
            if (matchesDigest(file, release, hashing)) return;
            check();
            require(file.delete(), "无法清理异常下载");
        }
        throw new IOException("文件校验失败，请重新下载");
    }

    void receive(InputStream input, File file, long offset, long size, Progress progress) throws IOException {
        check();
        require(offset == 0 || offset == file.length(), "缓存长度已变化");
        try (FileOutputStream output = new FileOutputStream(file, offset != 0)) {
            byte[] chunk = new byte[128 * 1024];
            long count = offset;
            int n;
            progress.report(count, size);
            while (true) {
                check();
                try { n = input.read(chunk); }
                catch (IOException failure) { check(); throw new RemoteFailure(failure); }
                if (n == -1) break;
                check();
                count += n;
                if (count > size) throw new RemoteFailure("下载超过清单大小");
                output.write(chunk, 0, n);
                progress.report(count, size);
            }
            output.getFD().sync();
            check();
            if (count != size) throw new RemoteFailure("下载中断，可继续下载");
        }
    }

    void verify(File file, UpdateManifest target) throws Exception {
        verify(file, target, (bytes, total) -> {});
    }

    void verify(File file, UpdateManifest target, Progress progress) throws Exception {
        require(matchesDigest(file, target, progress), "文件校验失败，请重新下载");
    }

    private boolean matchesDigest(File file, UpdateManifest target, Progress progress) throws Exception {
        check();
        require(file.isFile() && file.length() == target.size, "文件未下载完整");
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        try (FileInputStream source = new FileInputStream(file)) {
            byte[] buffer = new byte[131072];
            long read = 0;
            progress.report(0, target.size);
            int n;
            while ((n = source.read(buffer)) != -1) {
                check();
                hash.update(buffer, 0, n);
                long previous = read;
                read += n;
                if (previous * 100 / target.size != read * 100 / target.size) progress.report(read, target.size);
            }
        }
        check();
        return target.sha256.equals(OtaPreflight.hex(hash.digest()));
    }
}
