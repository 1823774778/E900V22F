package com.e900v22f.suite;

/** HID Report Reference descriptor entries for the CMCC G.722.1 remote family. */
final class RemoteProfile {
    private boolean key, status, ambiguous;
    int audio = -1, command = -1;

    void add(int handle, byte[] reference, boolean notify, boolean writable) {
        if (handle < 0 || reference == null || reference.length != 2) return;
        int id = reference[0] & 255, type = reference[1] & 255;
        if (type == 1 && id == 0xf8) key = true;
        if (type == 1 && id == 0xf9) status = true;
        if (id == 0xfc && type == 1 && notify) {
            ambiguous |= audio != -1;
            audio = handle;
        }
        if (id == 0xfb && (type == 2 || type == 3) && writable) {
            ambiguous |= command != -1;
            command = handle;
        }
    }

    String summary() {
        if (ambiguous) return "多个语音接口";
        String found = (key ? " F8" : "") + (status ? " F9" : "") + (command >= 0 ? " FB" : "") + (audio >= 0 ? " FC" : "");
        return found.isEmpty() ? "无匹配报告" : found.trim();
    }

    boolean matches() {
        return key && status && !ambiguous && audio >= 0 && command >= 0 && audio != command;
    }
}
