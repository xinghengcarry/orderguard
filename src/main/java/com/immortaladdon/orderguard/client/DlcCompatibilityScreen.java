package com.immortaladdon.orderguard.client;

import com.immortaladdon.orderguard.*;
import com.immortaladdon.orderguard.compat.*;
import com.tearhpi.uikit.layout.UiRect;
import com.tearhpi.uikit.theme.UiTheme;
import java.util.*;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** 启动后展示，沿用核心窗口；关闭提示不会修改 DLC 或排序。 */
public final class DlcCompatibilityScreen extends OrderGuardScreen {
    private record Line(FormattedCharSequence text, int color) { }
    private final Screen parent;
    private final CompatibilityView view = new CompatibilityView(CompatibilityMonitor::result);
    private List<Line> lines = List.of();
    private int page, capacity;
    private boolean details;
    private String status = "完整证据保存在兼容报告中";
    public DlcCompatibilityScreen(Screen parent) {
        super("DLC 兼容检测"); this.parent = parent;
    }
    @Override public void tick() {
        super.tick();
        if (view.refresh()) { page = 0; status = "检测结果已更新，完整证据保存在兼容报告中"; layout(window()); }
    }
    @Override protected void layout(UiRect window) {
        CompatResult result = view.result();
        capacity = Math.max(1, (window.h() - 174) / 12);
        List<Line> next = new ArrayList<>();
        List<CompatPresentation.Card> cards = CompatPresentation.cards(result);
        if (cards.isEmpty()) addLines(next, result.summary(), UiTheme.T1);
        for (CompatPresentation.Card card : cards) {
            int color = card.repaired() ? 0x93D6A0 : card.level() == CompatFinding.Level.ERROR ? UiTheme.DANGER
                    : card.level() == CompatFinding.Level.INFO ? UiTheme.T2 : UiTheme.GOLD;
            addLines(next, "[" + card.label() + "] " + card.title(), color);
            if (!card.sources().isEmpty()) addLines(next, "涉及：" + String.join("、", card.sources()), UiTheme.T1);
            addLines(next, card.impact(), UiTheme.T2);
            addLines(next, card.advice(), UiTheme.T2);
            if (details) for (CompatFinding finding : card.evidence()) {
                addLines(next, finding.title() + "：" + finding.detail(), UiTheme.T2);
                if (!finding.sources().isEmpty()) addLines(next, "文件：" + String.join("；", finding.sources()), UiTheme.T2);
            }
            addLines(next, " ", UiTheme.T2);
        }
        lines = List.copyOf(next); rebuild();
    }
    private void addLines(List<Line> output, String text, int color) {
        font.split(Component.literal(text), Math.max(40, window().w() - 24)).forEach(line -> output.add(new Line(line, color)));
    }
    private int pages() { return Math.max(1, (lines.size() + capacity - 1) / capacity); }
    private void rebuild() {
        clearWidgets(); page = Math.max(0, Math.min(page, pages() - 1));
        UiRect w = window(); int y = w.bottom() - 52;
        button(w.x() + 12, y - 28, 48, "上一页", () -> { page--; rebuild(); }).active = page > 0;
        button(w.right() - 60, y - 28, 48, "下一页", () -> { page++; rebuild(); }).active = page + 1 < pages();
        button(Math.round(w.centerX()) - 112, y, 72, details ? "收起详情" : "查看详情", () -> { details = !details; page = 0; layout(window()); });
        button(Math.round(w.centerX()) - 36, y, 72, "打开报告", () -> {
            try {
                view.writeReport(CompatReport.path());
                Util.getPlatform().openFile(CompatReport.path().toFile());
            } catch (Exception failure) { status = "打开失败，报告位于 logs/orderguard-compatibility.json"; OrderGuardMod.LOG.warn("[序衡] 打开兼容报告失败", failure); }
            layout(window());
        }).active = view.result().ready() && view.result().enabled();
        button(Math.round(w.centerX()) + 40, y, 72, "知道了", this::onClose);
    }
    @Override protected void renderContent(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        CompatResult result = view.result();
        UiRect w = window(); heading(graphics, CompatPresentation.summary(result) + " · " + result.extensions().size() + " 个 DLC");
        for (int row = 0; row < capacity && page * capacity + row < lines.size(); row++) {
            Line line = lines.get(page * capacity + row);
            graphics.drawString(font, line.text(), w.x() + 12, w.y() + 86 + row * 12, line.color());
        }
        graphics.drawCenteredString(font, (page + 1) + " / " + pages(), Math.round(w.centerX()), w.bottom() - 72, UiTheme.T2);
        graphics.drawCenteredString(font, font.plainSubstrByWidth(status, w.w() - 24), Math.round(w.centerX()), w.bottom() - 17, UiTheme.T2);
    }
    @Override protected boolean contentScrolled(double x, double y, double delta) {
        if (delta != 0) { page += delta < 0 ? 1 : -1; rebuild(); return true; }
        return false;
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.setScreen(parent); }
}
