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

import javax.net.ssl.HttpsURLConnection;

import static com.e900v22f.suite.UpdateManifest.require;

/** A foreground request with bounded redirects, content-addressed resume and no external URLs. */
final class UpdateTransfer {
    interface Progress { void report(long bytes, long total); }
    private volatile boolean cancelled;
    private volatile HttpURLConnection active;

    void cancel() {
        cancelled = true;
        HttpURLConnection connection = active;
        if (connection != null) new Thread(connection::disconnect, "e900-disconnect").start();
    }

    void check() throws IOException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("操作已取消");
    }

    static boolean trusted(URL url) {
        if (!"https".equalsIgnoreCase(url.getProtocol()) || url.getUserInfo() != null || url.getRef() != null
                || (url.getPort() != -1 && url.getPort() != 443)) return false;
        String host = url.getHost().toLowerCase(Locale.ROOT);
        if ("github.com".equals(host)) {
            String path = url.getPath();
            return path.startsWith("/" + UpdateManifest.REPOSITORY + "/releases/")
                    && !path.contains("..") && !path.contains("%") && !path.contains("\\");
        }
        return "release-assets.githubusercontent.com".equals(host) || "objects.githubusercontent.com".equals(host)
                || "github-releases.githubusercontent.com".equals(host);
    }

    private HttpURLConnection open(String source, long offset) throws IOException {
        URL url = new URL(source);
        for (int hop = 0; hop <= 5; hop++) {
            check();
            require(trusted(url), "更新服务器地址不可信");
            HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
            active = connection;
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setRequestProperty("User-Agent", "E900V22F-Updater/1");
            connection.setRequestProperty("Accept-Encoding", "identity");
            connection.setRequestProperty("Cache-Control", "no-cache");
            if (offset > 0) connection.setRequestProperty("Range", "bytes=" + offset + "-");
            int code;
            try {
                check();
                code = connection.getResponseCode();
                if (code == 200 || (offset > 0 && code == 206)) return connection;
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = connection.getHeaderField("Location");
                    require(location != null, "下载重定向无效");
                    url = new URL(url, location);
                } else if (code == 404) throw new IOException("GitHub 暂无此版本的发布文件");
                else throw new IOException("GitHub 暂不可用（HTTP " + code + "）");
            } catch (IOException | RuntimeException failed) {
                connection.disconnect();
                throw failed;
            }
            connection.disconnect();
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

    private byte[] manifestFile(String name, int limit) throws IOException {
        HttpURLConnection conn = open(UpdateManifest.RELEASES + "latest/download/" + name, 0);
        try {
            require(conn.getContentLengthLong() <= limit, "发布清单过大");
            return read(conn.getInputStream(), limit);
        } finally { conn.disconnect(); active = null; }
    }

    UpdateManifest latest(byte[] key, String channel) throws Exception {
        byte[] data = manifestFile("latest.json", UpdateManifest.MAX_MANIFEST);
        byte[] signature = manifestFile("latest.json.sig", UpdateManifest.SIGNATURE_SIZE);
        check();
        return UpdateManifest.verify(data, signature, key, channel);
    }

    static long start(int code, long offset, long size, String range, long contentLength) throws IOException {
        if (code == 200) offset = 0;  // CDN ignored Range. Never append a full response.
        else require(code == 206 && offset > 0 && offset < size &&
                ("bytes " + offset + "-" + (size - 1) + "/" + size).equals(range), "断点位置不匹配");
        require(contentLength == -1 || contentLength == size - offset, "下载长度与清单不符");
        return offset;
    }

    void download(UpdateManifest release, File file, Progress progress) throws IOException {
        check();
        if (file.length() > release.size) require(file.delete(), "无法清理异常下载");
        long offset = file.length();
        if (offset == release.size) return;
        HttpURLConnection conn = open(release.url, offset);
        try {
            offset = start(conn.getResponseCode(), offset, release.size, conn.getHeaderField("Content-Range"),
                    conn.getContentLengthLong());
            require(file.getParentFile().getUsableSpace() >= release.size - offset + 128L * 1048576L,
                    "内部存储不足，请清理空间后重试");
            try (InputStream source = conn.getInputStream()) {
                receive(source, file, offset, release.size, progress);
            }
        } finally { conn.disconnect(); active = null; }
    }

    void receive(InputStream input, File file, long offset, long size, Progress progress) throws IOException {
        require(offset == 0 || offset == file.length(), "缓存长度已变化");
        try (FileOutputStream output = new FileOutputStream(file, offset != 0)) {
            byte[] chunk = new byte[128 * 1024];
            long count = offset;
            int n;
            progress.report(count, size);
            while ((n = input.read(chunk)) != -1) {
                check();
                count += n;
                require(count <= size, "下载超过清单大小");
                output.write(chunk, 0, n);
                progress.report(count, size);
            }
            output.getFD().sync();
            check();
            require(count == size, "下载中断，可继续下载");
        }
    }

    void verify(File file, UpdateManifest target) throws Exception {
        verify(file, target, (bytes, total) -> {});
    }

    void verify(File file, UpdateManifest target, Progress progress) throws Exception {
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
        require(target.sha256.equals(OtaPreflight.hex(hash.digest())), "文件校验失败，请重新下载");
    }
}
