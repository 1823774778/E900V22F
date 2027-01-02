package cn.tide.tv;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

enum SpeechFiles {
    SPEECH("中文语音识别", "cn-c648f5d5", "Vosk 中文 0.22 · 65 MiB"),
    QWEN("本地问答", "qwen2.5-0.5b-instruct-q4_0.gguf", "Qwen2.5 0.5B · 409 MiB");

    private static final String SOURCE = "https://raw.githubusercontent.com/1823774778/E900V22F/"
            + "f7e74ddf1b5aca0c233247b64cb65bc745bf734a/tide/src/main/assets/listen/";
    private static final String RELEASE = "https://github.com/1823774778/E900V22F/releases/download/voice-qwen-v1/";
    private static final String[] INVENTORY = {
        "README 82 7362be411c609f2a1c9d2dfe22c2d72555c15eb90bfe47c41772f49ef94840ce",
        "am/final.mdl 15901896 91eda2c04c4f599361cb92b0e5298ccdf6b3c7a1fa52bfcefcd2c4e07aa1c131",
        "conf/mfcc.conf 153 6c326fea5741c2d78be12f76eb1b36ea2ace040da9e355e4cfe6bb80e5f7d5ab",
        "conf/model.conf 289 468a8125c07530f96adcc219a0a5f993e8e0721ccf18acbd3169b77fc685fb9b",
        "graph/disambig_tid.int 234 c9200318c2a265549ebfbea7e0176fa62e131e953abd140c9b0b39fe61e24015",
        "graph/Gr.fst 26082259 46d41a9b1723abccdcb354d731a5b58d87c060100d88ada1a3e31220f52b0434",
        "graph/HCLr.fst 16158762 798af0d9ba6f2d727747f58e1e7b2305f8618bc8ea7f6c51beecd8a2c965b965",
        "graph/phones/word_boundary.int 7161 11ca784b99f03188b451fb54714c2de3dd694e662a5f88e82df435c2789b9aec",
        "ivector/final.dubm 168048 e33276cbd548c0a03ae5812c98115940614997dff23a6d59968af6eaf7630ff8",
        "ivector/final.ie 9927287 c39d46fbff04efb7baa9660ae7a728b0e2f35a4a1250b56ed3a599e26956df86",
        "ivector/final.mat 44975 42706d88818070ea0d0182b4d11367ba52a13b9a2be45630f60858a422109ada",
        "ivector/global_cmvn.stats 1090 b267dc89c1556fdd5bc358f0a480929da1743eeccfa06a67daf8db629ca336bb",
        "ivector/online_cmvn.conf 0 e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        "ivector/splice.conf 35 9f0c5f7c82d18eaf25d8bce470efa9f7741f88411fe428774bc0a9bb69a24756",
    };
    private static final ExecutorService transfers = Executors.newSingleThreadExecutor();
    final String title, folder, detail;
    private volatile String status = "";
    private volatile boolean busy;

    SpeechFiles(String title, String folder, String detail) {
        this.title = title;
        this.folder = folder;
        this.detail = detail;
    }

    static String[] inventory() { return INVENTORY.clone(); }

    static boolean downloading() { return SPEECH.busy || QWEN.busy; }

    File file(Context context) { return new File(context.getNoBackupFilesDir(), folder); }
    boolean ready(Context context) {
        File target = file(context);
        return this == SPEECH ? target.isDirectory() : target.length() == 428730208L;
    }

    /**
     * Use a narrower decoder search on the 32-bit box. Only the small runtime
     * config differs. Keep the verified download intact and link the model data.
     * Android 9 may deny hard links for apps, so also support symbolic links.
     */
    static File decoderFolder(File source) {
        try {
            return tunedDecoderFolder(source);
        } catch (IOException | RuntimeException unsupported) {
            return source;
        }
    }

    static File tunedDecoderFolder(File source) throws IOException {
        Path original = source.toPath();
        Path tuned = original.resolveSibling(source.getName() + "-tv");
        for (String entry : INVENTORY) {
            String name = entry.split(" ", 2)[0];
            if (name.equals("README") || name.equals("conf/model.conf")) continue;
            Path input = original.resolve(name);
            Path target = tuned.resolve(name);
            Files.createDirectories(target.getParent());
            if (!Files.exists(target)) {
                try {
                    Files.createLink(target, input);
                } catch (IOException | UnsupportedOperationException denied) {
                    try {
                        Files.createSymbolicLink(target, input.toAbsolutePath());
                    } catch (IOException | RuntimeException unavailable) {
                        unavailable.addSuppressed(denied);
                        throw unavailable;
                    }
                }
            }
            if (!Files.isSameFile(input, target)) throw new IOException("Decoder link differs at " + name);
        }
        String config = new String(Files.readAllBytes(original.resolve("conf/model.conf")),
                StandardCharsets.UTF_8);
        String adjusted = config.replace("--max-active=5000", "--max-active=3000")
                .replace("--beam=12.0", "--beam=10.5");
        if (adjusted.equals(config)) return source;
        // Kaldi's looped decoder defaults to 24 input frames per chunk.
        // Halve the wait for fresh acoustic scores, keeping subsampling (3) intact.
        if (!adjusted.contains("--frames-per-chunk=")) adjusted += "\n--frames-per-chunk=12\n";
        Path settings = tuned.resolve("conf/model.conf");
        byte[] data = adjusted.getBytes(StandardCharsets.UTF_8);
        if (!Files.exists(settings) ||
                !java.util.Arrays.equals(data, Files.readAllBytes(settings))) {
            Path temp = settings.resolveSibling("model.conf.tmp");
            Files.write(temp, data);
            Files.move(temp, settings, StandardCopyOption.ATOMIC_MOVE);
        }
        return tuned.toFile();
    }

    HarborActivity.Entry row(HarborActivity host, int icon) {
        String note = ready(host) ? "已安装 · " + detail : status.isEmpty() ? detail : status;
        return new HarborActivity.Entry(icon, title, note, () -> {
            if (ready(host)) {
                TalkActivity.open(host, this == SPEECH);
            } else if (busy) {
                host.tip(status);
            } else {
                host.confirm(title, detail + "\n从 GitHub 下载并校验，完成后自动启用。", "下载", () -> start(host));
            }
        });
    }

    private synchronized void start(HarborActivity host) {
        if (busy || ready(host)) return;
        busy = true;
        status = "等待下载";
        host.refreshSoon();
        Context app = host.getApplicationContext();
        java.lang.ref.WeakReference<HarborActivity> owner = new java.lang.ref.WeakReference<>(host);
        transfers.execute(() -> {
            try {
                File destination = file(app);
                File staging = new File(destination.getPath() + ".partial");
                if (this == QWEN) {
                    fetch(app, RELEASE + folder, staging, 428730208L,
                            "7671c0c304e6ce5a7fc577bcb12aba01e2c155cc2efd29b2213c95b18edaf6ed", "");
                } else {
                    int index = 0;
                    for (String entry : INVENTORY) {
                        String[] fields = entry.split(" ");
                        fetch(app, SOURCE + fields[0], new File(staging, fields[0]), Long.parseLong(fields[1]),
                                fields[2], (++index) + "/" + INVENTORY.length + " · ");
                    }
                }
                if (!staging.renameTo(destination)) throw new IOException("rename");
                status = "";
                if (this == SPEECH) Microphone.warm(app);
            } catch (Exception failed) {
                status = "下载或校验失败 · 点按重试";
            } finally {
                busy = false;
                new Handler(Looper.getMainLooper()).post(() -> {
                    HarborActivity activity = owner.get();
                    if (activity != null && !activity.isDestroyed()) activity.refreshSoon();
                });
            }
        });
    }

    private void fetch(Context context, String url, File path, long size, String digest, String prefix) throws Exception {
        File parent = path.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("storage");
        if (size == 0 && !path.exists() && !path.createNewFile()) throw new IOException("empty file");
        String proxy = UpdateService.state(context).getString("mirror", "");
        String[] routes = proxy.isEmpty() ? new String[]{""} : new String[]{proxy, ""};
        for (String mirror : routes) {
            try {
                new ReleaseLink(mirror).weights(url, size, path,
                        n -> status = prefix + "下载中 " + n * 100 / Math.max(1, size) + "%");
                MessageDigest sha = MessageDigest.getInstance("SHA-256");
                try (InputStream input = new FileInputStream(path)) {
                    byte[] bytes = new byte[65536];
                    int length;
                    while ((length = input.read(bytes)) != -1) sha.update(bytes, 0, length);
                }
                if (path.length() == size && new java.math.BigInteger(1, sha.digest())
                        .equals(new java.math.BigInteger(digest, 16))) return;
                if (!path.delete()) throw new IOException("checksum");
            } catch (IOException failure) {
                if (mirror.isEmpty()) throw failure;
            }
        }
        throw new IOException("checksum");
    }

    static String text(Context context, String file) throws IOException {
        try (InputStream source = context.getAssets().open(file);
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int length;
            while ((length = source.read(buffer)) != -1) bytes.write(buffer, 0, length);
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
