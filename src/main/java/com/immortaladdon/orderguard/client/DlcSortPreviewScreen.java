package com.immortaladdon.orderguard.client;

import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.OrderGuardConfig;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.sort.*;
import com.immortaladdon.orderguard.table.Baseline;
import com.immortaladdon.orderguard.table.Tables;
import java.util.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import com.tearhpi.uikit.layout.UiRect;
import com.tearhpi.uikit.render.UiPaint;
import com.tearhpi.uikit.screen.UiPopover;
import com.tearhpi.uikit.theme.UiTheme;
import com.tearhpi.uikit.widget.UiButton;

/**
 * 按待应用排序规则计算职业和天赋的旧序号、目标序号，并以只读方式展示结果。
 *
 * <p>核心基线段不列入 DLC 预览；天赋可以按 {@code theme()} 映射到职业组，无法归组的扩展天赋仍归入“其他”。
 * 读取失败、规则停用或顺序校验失败时只显示错误，不写入配置，也不改动当前世界的表。</p>
 */
public final class DlcSortPreviewScreen extends OrderGuardScreen {
    private record Option(String id, String label) { }
    /** 天赋 theme 对不上任何 DLC 职业组时的兜底归属，与 {@link DlcCatalog} 的分组口径一致。 */
    private static final String OTHER = "_OTHER_TALENTS";
    private final Screen parent;
    private final List<DlcGroup> groups;
    private final boolean defaultOrder;
    private LayoutPreview model;
    private List<LayoutPreview.Row> rows = List.of();
    private String table = "profession", error = "";
    /** 天赋页的职业筛选："" = 全部；否则为 DlcGroup.id。 */
    private String ownerFilter = "";
    private int page, capacity, left, panel;
    public DlcSortPreviewScreen(Screen parent, List<DlcGroup> groups, boolean defaultOrder) {
        super("实际序号预览"); this.parent = parent; this.groups = List.copyOf(groups); this.defaultOrder = defaultOrder;
    }
    @Override protected void layout(UiRect window) {
        panel = window.w() - 24; left = window.x() + 12;
        capacity = Math.max(1, (window.h() - 122) / 14);
        load(); rebuild();
    }
    private void load() {
        try {
            if (model == null) {
                Map<String, Snapshot> snapshots = OrderGuard.sortSnapshots();
                Map<String, List<String>> baselines = Map.of("profession", Baseline.of("profession"), "talent", Baseline.of("talent"));
                OrderGuardConfig source = DlcOrdering.editableConfig();
                OrderGuardConfig pending = DlcOrdering.pending(source, groups, source.dlcOrder, defaultOrder);
                if (!DlcOrdering.canApply(pending)) throw new IllegalStateException("排序已在配置中停用");
                LayoutOrdering.Rules rules = LayoutOrdering.resolve(pending.sortOptions(), snapshots, baselines);
                model = LayoutPreview.query(rules, snapshots, baselines,
                        (id, ordered) -> Tables.byId(id).validateOrder(ordered));
            }
            rows = model.table(table).rows().stream()
                    .filter(row -> !"talent".equals(table) || ownerFilter.isEmpty() || ownerFilter.equals(row.owner())).toList();
            error = "";
        } catch (RuntimeException failure) { error = "无法读取预览，请返回菜单检查设置"; rows = List.of(); }
    }
    private List<DlcGroup> displayedGroups() { return model == null ? groups : model.groups(); }
    private String ownerLabel() {
        if (ownerFilter.isEmpty()) return "职业：全部";
        for (DlcGroup group : displayedGroups()) if (group.id().equals(ownerFilter))
            return "职业：" + font.plainSubstrByWidth(group.title(), 90);
        return "职业：其他扩展";
    }
    private int pages() { return Math.max(1, (rows.size() + capacity - 1) / capacity); }
    private void rebuild() {
        clearWidgets(); page = Math.max(0, Math.min(page, pages() - 1));
        button(left, window().y() + 36, 64, "职业", () -> { table = "profession"; page = 0; load(); rebuild(); });
        button(left + 70, window().y() + 36, 64, "天赋", () -> { table = "talent"; page = 0; load(); rebuild(); });
        boolean talentGroups = displayedGroups().stream().anyMatch(group -> !group.talents().isEmpty());
        UiButton filter = button(left + 144, window().y() + 36, 118, ownerLabel(), this::openOwnerMenu);
        filter.active = "talent".equals(table) && talentGroups;
        button(left, window().bottom() - 32, 50, "上一页", () -> { page--; rebuild(); }).active = page > 0;
        button(left + panel - 50, window().bottom() - 32, 50, "下一页", () -> { page++; rebuild(); }).active = page + 1 < pages();
        button(Math.round(window().centerX()) - 36, window().bottom() - 32, 72, "返回排序", this::onClose);
    }
    private void openOwnerMenu() { openPopover(new OwnerMenu()); }
    /** 天赋页的职业筛选二级菜单：全部 + 每个「带扩展天赋的 DLC 组」，条目过多时滚轮翻页。 */
    private final class OwnerMenu implements UiPopover {
        private final List<Option> options;
        private final UiRect bounds;
        private int scroll;
        private OwnerMenu() {
            List<Option> list = new ArrayList<>();
            list.add(new Option("", "全部"));
            for (DlcGroup group : displayedGroups()) if (!group.talents().isEmpty())
                list.add(new Option(group.id(), group.title().equals(OTHER) ? "其他扩展天赋" : group.title()));
            this.options = List.copyOf(list);
            int height = Math.min(options.size() * 17 + 7, window().h() - 74);
            this.bounds = new UiRect(left + 144, window().y() + 60, 176, height);
        }
        @Override public UiRect bounds() { return bounds; }
        @Override public boolean modal() { return true; }
        @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            UiPaint.fill(graphics, bounds, 10.0f, 0xF20D1322);
            UiPaint.stroke(graphics, bounds, 10.0f, 1.0f, 0x66FFD166);
            int visible = Math.max(1, (bounds.h() - 7) / 17);
            scroll = Math.min(scroll, Math.max(0, options.size() - visible));
            for (int i = 0; i < visible && i + scroll < options.size(); i++) {
                Option option = options.get(i + scroll);
                int y = bounds.y() + 4 + i * 17;
                if (mouseY >= y && mouseY < y + 17 && mouseX >= bounds.x() + 2 && mouseX < bounds.right() - 2)
                    UiPaint.fill(graphics, bounds.x() + 2, y, bounds.w() - 4, 17, 4.0f, 0x22FFFFFF);
                boolean current = option.id().equals(ownerFilter);
                DlcGroup group = findGroup(option.id());
                boolean hasIcon = group != null && !group.professions().isEmpty();
                if (hasIcon) professionIcon(graphics, group, bounds.x() + 7, y + 2, 13);
                graphics.drawString(font, option.label(), bounds.x() + (hasIcon ? 26 : 9), y + 5,
                        current ? 0xF4D48A : 0xAFBEC8);
            }
            if (options.size() > visible)
                graphics.drawCenteredString(font, (scroll + 1) + "-" + Math.min(options.size(), scroll + visible)
                        + " / " + options.size(), Math.round(bounds.centerX()), bounds.bottom() - 11, UiTheme.T2);
        }
        @Override public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (button == 0 && bounds.contains(mouseX, mouseY)) {
                int index = (int) ((mouseY - bounds.y() - 4) / 17) + scroll;
                if (index >= 0 && index < options.size()) {
                    ownerFilter = options.get(index).id();
                    closePopover(); page = 0; load(); rebuild();
                }
                return true;
            }
            closePopover();
            return true;
        }
        @Override public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
            int visible = Math.max(1, (bounds.h() - 7) / 17);
            int max = Math.max(0, options.size() - visible);
            int next = scroll + (delta < 0 ? 1 : -1);
            if (next < 0 || next > max) return false;
            scroll = next; return true;
        }
        private DlcGroup findGroup(String id) {
            for (DlcGroup group : displayedGroups()) if (group.id().equals(id)) return group;
            return null;
        }
    }
    @Override protected void renderContent(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        heading(graphics, "当前 → 新序号    DLC 内容");
        for (int row = 0; row < capacity && page * capacity + row < rows.size(); row++) {
            LayoutPreview.Row entry = rows.get(page * capacity + row);
            String text = entry.before() + " → " + entry.after();
            int color = entry.before() == entry.after() ? 0xAFBEC8 : 0xF4D48A;
            graphics.drawString(font, text, left, window().y() + 82 + row * 14, color);
            graphics.drawString(font, font.plainSubstrByWidth(entry.title(), panel - 100), left + 84, window().y() + 82 + row * 14, color);
        }
        if (!error.isEmpty()) graphics.drawCenteredString(font, error, Math.round(window().centerX()), window().y() + 96, UiTheme.DANGER);
        graphics.drawCenteredString(font, (page + 1) + " / " + pages() + " · 预览不改写当前世界", Math.round(window().centerX()), window().bottom() - 47, UiTheme.T2);
    }
    @Override protected boolean contentScrolled(double x, double y, double delta) {
        if (delta != 0) { page += delta < 0 ? 1 : -1; rebuild(); return true; }
        return false;
    }
    @Override public void onClose() { minecraft.setScreen(parent); }
}
