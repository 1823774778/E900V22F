package com.e900v22f.suite;

import java.io.*;
import java.net.URL;
import java.security.MessageDigest;
import javax.net.ssl.HttpsURLConnection;

final class VoiceWeights {
    static final String FILE = "qwen2.5-0.5b-instruct-q4_0.gguf";
    static final long SIZE = 428730208L;
    static final String HASH = "7671c0c304e6ce5a7fc577bcb12aba01e2c155cc2efd29b2213c95b18edaf6ed";
    static final String URL_BASE = UpdateManifest.RELEASES + "download/voice-qwen-v1/" + FILE;
    static final String FAST = "https://gh-proxy.com/" + URL_BASE;
    private final UpdateTransfer transfer = new UpdateTransfer(false);
    private volatile HttpsURLConnection active;
    interface Feedback { void show(String route, int percent); }

    void cancel() {
        transfer.cancel();
        HttpsURLConnection c = active;
        if (c != null) new Thread(c::disconnect,"model-stop").start();
    }

    void install(boolean proxy, File part, File target, Feedback status) throws Exception {
        if (part.length() > SIZE && !part.delete()) throw new IOException();
        for (int attempt = proxy ? 0 : 1; attempt <= 1; attempt++) {
            transfer.check();
            try { download(attempt == 0 ? FAST : URL_BASE,part,status); }
            catch (IOException failure) {
                transfer.check();
                if (attempt == 0) continue;
                throw failure;
            }
            status.show("正在校验模型",100);
            boolean verified = valid(part);
            transfer.check();
            if (verified) {
                if (!part.renameTo(target)) throw new IOException();
                return;
            }
            if (!part.delete()) throw new IOException();
        }
        throw new IOException("模型校验失败");
    }

    private boolean valid(File file) throws Exception {
        if (file.length() != SIZE) return false;
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[131072];
            int n;
            while ((n = input.read(buffer)) != -1) {
                transfer.check();
                digest.update(buffer,0,n);
            }
        }
        return HASH.equals(OtaPreflight.hex(digest.digest()));
    }

    private void download(String source, File part, Feedback status) throws Exception {
        long offset = part.length();
        if (offset >= SIZE) return;
        boolean proxy = FAST.equals(source);
        URL url = new URL(source);
        for (int hop = 0; hop <= 5; hop++) {
            transfer.check();
            if (!url.toString().equals(source) && !(UpdateTransfer.trusted(url)
                    && (proxy || !"gh-proxy.com".equalsIgnoreCase(url.getHost())))) throw new IOException();
            HttpsURLConnection c = (HttpsURLConnection)url.openConnection();
            active = c;
            try {
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(8000);
                c.setReadTimeout(15000);
                c.setRequestProperty("Accept-Encoding","identity");
                if (offset > 0) c.setRequestProperty("Range","bytes="+offset+"-");
                int code = c.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String next = c.getHeaderField("Location");
                    if (next == null) throw new IOException();
                    url = new URL(url,next);
                    continue;
                }
                long start = UpdateTransfer.start(code,offset,SIZE,c.getHeaderField("Content-Range"),c.getContentLengthLong());
                try (InputStream in = c.getInputStream()) {
                    transfer.receive(in,part,start,SIZE,(n,total) -> {
                        int value = (int)(100*n/total);
                        status.show(proxy ? "加速下载" : "直连下载",value);
                    });
                }
                return;
            } finally {
                active = null;
                c.disconnect();
            }
        }
        throw new IOException();
    }
}
