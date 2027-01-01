package cn.tide.tv;

/** HID Report Reference descriptor entries for the CMCC G.722.1 remote family. */
final class RemoteProfile {
    private boolean ambiguous;
    int key = -1, status = -1, audio = -1, command = -1;

    void add(int handle, byte[] reference, boolean notify, boolean writable) {
        if (handle < 0 || reference == null || reference.length != 2) return;
        int id = reference[0] & 255, type = reference[1] & 255;
        if (type == 1 && id == 0xf8) key = handle;
        if (type == 1 && id == 0xf9) status = handle;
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
        String found = (key >= 0 ? " F8" : "") + (status >= 0 ? " F9" : "") + (command >= 0 ? " FB" : "") + (audio >= 0 ? " FC" : "");
        return found.isEmpty() ? "无匹配报告" : found.trim();
    }

    boolean matches() {
        return key >= 0 && status >= 0 && !ambiguous && audio >= 0 && command >= 0 && audio != command;
    }

    boolean includes(int index) {
        return index == key || index == status || index == command || index == audio;
    }
}
