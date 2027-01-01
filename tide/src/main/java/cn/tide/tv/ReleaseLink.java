package cn.tide.tv;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import javax.net.ssl.HttpsURLConnection;

/** One transfer per instance. Mirrors never supply a repository, file name or install command. */
final class ReleaseLink {
    private static final String RELEASES = "https://github.com/1823774778/E900V22F/releases/";
    private static final String REPORT = "latest/download/boot-contract.json";
    private static final String SAMPLE = "download/suite-build-33/Xiaobai.apk";
    private static final int PROBE_BYTES = 128 * 1024;
    private final String prefix;
    private volatile HttpsURLConnection active;
    private volatile boolean cancelled;

    ReleaseLink(String host) {
        if (!host.equals(MirrorDirectory.normalize(host))) throw new IllegalArgumentException("无效代理地址");
        prefix = host.isEmpty() ? "" : "https://" + host + "/";
    }

    void cancel() {
        cancelled = true;
        HttpsURLConnection request = active;
        if (request != null) request.disconnect();
    }

    private void check() throws InterruptedIOException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("操作已取消");
    }

    private HttpsURLConnection connect(String address, String range, int timeout) throws IOException {
        URL url = new URL(address);
        for (int redirect = 0; redirect <= 5; redirect++) {
            check();
            String host = url.getHost();
            if (!"https".equals(url.getProtocol()) || url.getUserInfo() != null || url.getPort() != -1
                    || !(host.equals("github.com") || host.endsWith(".githubusercontent.com")
                    || host.equals("www.moretools.app") || prefix.equals("https://" + host + "/"))) {
                throw new IOException("线路重定向无效");
            }
            for (InetAddress ip : InetAddress.getAllByName(host)) {
                if (ip.isAnyLocalAddress() || ip.isLoopbackAddress() || ip.isLinkLocalAddress()
                        || ip.isSiteLocalAddress() || ip.isMulticastAddress()
                        || (ip.getAddress().length == 16 && (ip.getAddress()[0] & 0xfe) == 0xfc)) {
                    throw new IOException("线路不是公网地址");
                }
            }
            check();
            HttpsURLConnection call = (HttpsURLConnection) url.openConnection();
            active = call;
            call.setConnectTimeout(timeout);
            call.setReadTimeout(timeout);
            call.setInstanceFollowRedirects(false);
            call.setUseCaches(false);
            call.setRequestProperty("User-Agent", "TideTV/1.0");
            call.setRequestProperty("Accept-Encoding", "identity");
            if (!range.isEmpty()) call.setRequestProperty("Range", range);
            check();
            int status = call.getResponseCode();
            if (status == 200 || status == 206) return call;
            String next = call.getHeaderField("Location");
            call.disconnect();
            if (status < 300 || status >= 400 || next == null) throw new IOException("HTTP " + status);
            url = new URL(url, next);
        }
        throw new IOException("重定向次数过多");
    }

    private void close() {
        HttpsURLConnection call = active;
        active = null;
        if (call != null) call.disconnect();
    }

    private String text(String url, int limit) throws IOException {
        try {
            HttpsURLConnection call = connect(url, "", 10000);
            if (call.getResponseCode() != 200 || call.getContentLengthLong() > limit) throw new IOException("响应格式异常");
            try (InputStream in = call.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    check();
                    if (bytes.size() + n > limit) throw new IOException("响应过大");
                    bytes.write(buffer, 0, n);
                }
                return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            close();
        }
    }

    String directory() throws IOException { return text(MirrorDirectory.PAGE, 1024 * 1024); }
    String report() throws IOException { return text(prefix + RELEASES + REPORT, 32768); }
    String ticket(int build) throws IOException { return text(base(build) + "tide.json", 16384); }

    private String base(int build) {
        return prefix + RELEASES + "download/tide-ota-" + build + "/";
    }

    // The public 33 file manager APK is a stable, fixed-length ZIP. Only read the prefix.
    String probe() throws IOException {
        long start = System.nanoTime();
        try {
            HttpsURLConnection call = connect(prefix + RELEASES + SAMPLE, "bytes=0-" + (PROBE_BYTES - 1), 5000);
            if (call.getResponseCode() == 206) {
                if (!("bytes 0-" + (PROBE_BYTES - 1) + "/6031844").equals(call.getHeaderField("Content-Range")))
                    throw new IOException("测速响应异常");
            } else if (call.getContentLengthLong() != 6031844) throw new IOException("测速文件不匹配");
            try (InputStream in = call.getInputStream()) {
                byte[] signature = {0x50, 0x4b, 3, 4};
                for (byte b : signature) if (in.read() != b) throw new IOException("代理未返回文件");
                long first = System.nanoTime();
                int left = PROBE_BYTES - 4;
                byte[] buffer = new byte[8192];
                while (left > 0) {
                    check();
                    if (System.nanoTime() - start > 12_000_000_000L) throw new InterruptedIOException();
                    int n = in.read(buffer, 0, Math.min(left, buffer.length));
                    if (n < 0) throw new EOFException();
                    left -= n;
                }
                double seconds = Math.max(.001, (System.nanoTime() - start) / 1e9);
                return String.format(Locale.ROOT, "%d ms  ·  %.2f MiB/s",
                        (first - start) / 1000000, PROBE_BYTES / 1048576.0 / seconds);
            }
        } finally {
            close();
        }
    }

    interface Progress { void bytes(long position) throws IOException; }

    static long startOffset(int code, String range, long length, long offset, long expected) throws IOException {
        if (code == 200 && (length < 0 || length == expected)) return 0;
        if (code == 206 && ("bytes " + offset + "-" + (expected - 1) + "/" + expected).equals(range)
                && (length < 0 || length == expected - offset)) return offset;
        throw new IOException("服务器返回的分段与升级包不匹配");
    }

    void download(TidePackage ticket, File file, Progress listener) throws IOException {
        downloadFile(base(ticket.build) + TidePackage.NAME, ticket.size, file, listener);
    }

    void weights(String path, long size, File file, Progress listener) throws IOException {
        downloadFile(prefix + path, size, file, listener);
    }

    private void downloadFile(String address, long size, File file, Progress listener) throws IOException {
        long offset = file.length();
        if (offset == size) return;
        if (offset > size) offset = 0;
        try {
            HttpsURLConnection call = connect(address,
                    offset == 0 ? "" : "bytes=" + offset + "-", 18000);
            long begin = startOffset(call.getResponseCode(), call.getHeaderField("Content-Range"),
                    call.getContentLengthLong(), offset, size);
            if (file.getParentFile().getUsableSpace() < size - begin + 64L * 1024 * 1024)
                throw new IOException("存储空间不足，请先清理应用");
            try (InputStream in = call.getInputStream(); RandomAccessFile saved = new RandomAccessFile(file, "rw")) {
                check();
                saved.setLength(begin);
                saved.seek(begin);
                byte[] buffer = new byte[65536];
                long count = begin;
                listener.bytes(begin);
                while (count < size) {
                    check();
                    int n = in.read(buffer, 0, (int) Math.min(buffer.length, size - count));
                    if (n == -1) throw new EOFException("连接中断，可继续下载");
                    saved.write(buffer, 0, n);
                    count += n;
                    listener.bytes(count);
                }
                saved.getFD().sync();
            }
        } finally {
            close();
        }
    }
}
