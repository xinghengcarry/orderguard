package com.immortaladdon.orderguard.client.presentation;

/** 按窗口尺寸计算分页；320×240 的最小常用 GUI 也能访问全部控件。 */
public record SortMenuLayout(int x, int width, int listTop, int rows, int footerTop) {
    public static final int ROW_HEIGHT = 34;
    public static SortMenuLayout of(int width, int height) {
        int panel = Math.min(560, width - 24);
        int footer = height - 56;
        return new SortMenuLayout((width - panel) / 2, panel, 74,
                Math.max(1, (footer - 32 - 74) / ROW_HEIGHT), footer);
    }
    public static SortMenuLayout within(int x, int y, int width, int height) {
        return new SortMenuLayout(x + 12, width - 24, y + 90,
                Math.max(1, (height - 160) / ROW_HEIGHT), y + height - 44);
    }
    public int pageCount(int entries) { return Math.max(1, (entries + rows - 1) / rows); }
    public int rowY(int index) { return listTop + index * ROW_HEIGHT; }
}
