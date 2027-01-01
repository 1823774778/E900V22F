package cn.tide.tv;

import android.content.Context;
import android.content.res.AssetManager;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

final class SpeechFiles {
    private SpeechFiles() {}

    static String text(Context context, String file) throws IOException {
        try (InputStream source = context.getAssets().open(file);
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            copy(source, bytes);
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    // One writer on the recognition executor. Only a complete tree becomes visible.
    static synchronized File unpack(Context context) throws IOException {
        File root = context.getNoBackupFilesDir();
        File ready = new File(root, "cn-c648f5d5");
        if (ready.isDirectory()) return ready;
        File staging = new File(root, "cn-c648f5d5.partial");
        extract(context.getAssets(), "listen", staging);
        if (!staging.renameTo(ready)) throw new IOException("model rename");
        return ready;
    }

    private static void extract(AssetManager assets, String path, File output) throws IOException {
        String[] parts = assets.list(path);
        if (parts == null) throw new IOException("asset inventory");
        if (parts.length == 0) {
            try (InputStream input = assets.open(path); FileOutputStream file = new FileOutputStream(output)) {
                copy(input, file);
                file.getFD().sync();
            }
            return;
        }
        if (!output.isDirectory() && !output.mkdirs()) throw new IOException("model storage");
        for (String part : parts) extract(assets, path + "/" + part, new File(output, part));
    }

    private static void copy(InputStream input, OutputStream output) throws IOException {
        byte[] buffer = new byte[32768];
        int length;
        while ((length = input.read(buffer)) != -1) output.write(buffer, 0, length);
    }
}
