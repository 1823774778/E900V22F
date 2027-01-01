package cn.tide.tv;

final class PanelWindow {
    static int start(int first, int selected, int size, int visible) {
        int lastStart = Math.max(0, size - visible);
        return Math.max(0, Math.min(lastStart, Math.max(selected - visible + 1, Math.min(first, selected))));
    }
}
