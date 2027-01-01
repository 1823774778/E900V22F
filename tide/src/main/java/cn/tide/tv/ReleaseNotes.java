package cn.tide.tv;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/** The installed image and the signed offer each carry just their own changelog section. */
final class ReleaseNotes {
    final String version;
    final String text;

    ReleaseNotes(String version, String notes) {
        this.version = version;
        text = notes.trim().replace("\r\n", "\n").replaceAll("(?m)^[-*] +", "•  ");
    }

    static ReleaseNotes installed(int number) {
        try {
            byte[] data = Files.readAllBytes(Paths.get("/system/etc/tide-changes.json"));
            return read(new String(data, StandardCharsets.UTF_8), number);
        } catch (IOException | JSONException | SecurityException unavailable) {
            return new ReleaseNotes("", "本机没有随附版本说明，检查更新后可查看新版内容。");
        }
    }

    static ReleaseNotes read(String raw, int number) throws JSONException, IOException {
        JSONObject info = new JSONObject(raw);
        if (number < 1 || info.getInt("build") != number || info.getString("notes").trim().isEmpty())
            throw new IOException("版本说明与本机固件不匹配");
        return new ReleaseNotes(info.getString("version"), info.getString("notes"));
    }

    String[] preview() {
        String[] rows = {"", "", ""};
        int count = 0;
        for (String line : text.split("\n")) {
            if (line.trim().isEmpty()) continue;
            rows[count++] = line.trim();
            if (count == rows.length) break;
        }
        return rows;
    }
}
