package com.immortaladdon.orderguard.client;

import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.OrderGuardConfig;
import com.immortaladdon.orderguard.sort.*;
import com.immortaladdon.orderguard.client.presentation.SortMenuLayout;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import com.tearhpi.uikit.layout.UiRect;
import com.tearhpi.uikit.theme.UiTheme;
import com.tearhpi.uikit.widget.UiButton;

/** 仅编辑下一次世界加载时使用的偏好；不会发送运行期改序包。 */
public final class DlcSortScreen extends OrderGuardScreen {
    private final Screen parent;
    private List<DlcGroup> groups = List.of(), defaults = List.of();
    private List<String> previous = List.of();
    private SortMenuLayout layout;
    private int page;
    private boolean loaded, reset, writable;
    private String status = "";

    public DlcSortScreen(Screen parent) { super("DLC 管理 · 序衡"); this.parent = parent; }

    @Override protected void beforeLayout() {
        if (!loaded) {
            loaded = true;
            try {
                defaults = OrderGuard.catalog();
                OrderGuardConfig settings = DlcOrdering.editableConfig();
                previous = settings.dlcOrder;
                groups = DlcOrder.ordered(defaults, previous.isEmpty() ? settings.pinsOf("profession") : previous);
                writable = true;
                status = groups.isEmpty() ? "当前没有可排序的 DLC 内容" : "调整分组顺序后，可预览职业与天赋序号";
            } catch (RuntimeException failure) {
                status = "无法读取 DLC 列表或设置，请检查日志";
                OrderGuardMod.LOG.error("[序衡] 排序菜单读取失败", failure);
            }
        }
    }

    @Override protected void layout(UiRect window) {
        layout = SortMenuLayout.within(window.x(), window.y(), window.w(), window.h());
        rebuild();
    }

    private void rebuild() {
        clearWidgets();
        button(window().right() - 86, window().y() + 9, 74, "异常图标排序", () -> minecraft.setScreen(new DebuffSortScreen(this)));
        button(layout.x(), window().y() + 36, 82, "职业／天赋排序", () -> {}).active = false;
        button(layout.x() + 88, window().y() + 36, 76, "内容开关", () -> minecraft.setScreen(new DlcContentScreen(this)));
        button(layout.x() + 170, window().y() + 36, 76, "兼容监测", () -> minecraft.setScreen(new DlcCompatibilityScreen(this)));
        page = Math.max(0, Math.min(page, layout.pageCount(groups.size()) - 1));
        int from = page * layout.rows();
        for (int row = 0; row < layout.rows() && from + row < groups.size(); row++) {
            int index = from + row;
            DlcGroup group = groups.get(index);
            int y = layout.rowY(row);
            String prefix = (index + 1) + ". ";
            UiButton label = button(layout.x() + 34, y, layout.width() - 86,
                    prefix + font.plainSubstrByWidth(group.title(), layout.width() - 100 - font.width(prefix)),
                    this::preview);
            label.setTooltip(Tooltip.create(Component.literal(group.title() + "\n职业 " + group.professions().size()
                    + " 个 · 扩展天赋 " + group.talents().size() + " 个\n上下移动会同时调整这两类内容")));
            button(layout.x() + layout.width() - 48, y, 20, "↑", () -> move(index, -1)).active = index > 0;
            button(layout.x() + layout.width() - 24, y, 20, "↓", () -> move(index, 1)).active = index + 1 < groups.size();
        }
        int navigation = layout.footerTop() - 26;
        button(layout.x() + 6, navigation, 48, "上一页", () -> { page--; rebuild(); }).active = page > 0;
        button(layout.x() + layout.width() - 54, navigation, 48, "下一页", () -> { page++; rebuild(); })
                .active = page + 1 < layout.pageCount(groups.size());
        int gap = 4, total = Math.min(282, layout.width()), x = layout.x() + (layout.width() - total) / 2, y = layout.footerTop();
        int saveWidth = total - 194;
        UiButton save = button(x, y, saveWidth, "保存排序", this::save);
        save.variant(UiButton.Variant.PRIMARY);
        save.active = writable && (!groups.isEmpty() || reset);
        save.setTooltip(Tooltip.create(Component.literal("下次加载世界改变实际序号。旧存档按数字记录的 DLC 职业／天赋需要备份并核验。")));
        button(x + saveWidth + gap, y, 52, "预览", this::preview).active = !groups.isEmpty();
        button(x + saveWidth + 60, y, 78, "恢复默认", () -> { groups = defaults; reset = true; page = 0; status = "默认排序已恢复，点击保存后生效"; rebuild(); }).active = writable;
        button(x + total - 52, y, 52, "返回", this::onClose);
    }

    private void move(int index, int direction) {
        groups = DlcOrder.move(groups, index, direction);
        reset = false;
        page = (index + direction) / layout.rows();
        status = "排序已调整，点击保存后在下次加载世界生效";
        rebuild();
    }

    private void save() {
        try {
            OrderGuardConfig saved = DlcOrdering.save(groups, previous, reset);
            previous = reset ? List.of() : DlcOrder.savedIds(groups, previous);
            status = DlcOrdering.canApply(saved) ? "已保存；下次加载世界应用，联机时以主机布局为准"
                    : "已保存；配置关闭重排，需启用职业／天赋 canonical 后重启";
        } catch (Exception failure) {
            status = "保存失败，原设置保留；请检查日志";
            OrderGuardMod.LOG.error("[序衡] 排序菜单保存失败", failure);
        }
    }

    private void preview() { minecraft.setScreen(new DlcSortPreviewScreen(this, groups, reset)); }

    @Override protected void renderContent(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        String mode = minecraft.level == null ? "保存后在下次加载世界应用" : "当前世界保持原序 · 联机排序由主机决定";
        heading(graphics, mode);
        graphics.drawString(font, "本体职业与天赋：顺序固定", layout.x(), window().y() + 78, UiTheme.GOLD);
        int from = page * layout.rows();
        for (int row = 0; row < layout.rows() && from + row < groups.size(); row++) {
            DlcGroup group = groups.get(from + row);
            professionIcon(graphics, group, layout.x() + 6, layout.rowY(row), 20);
            graphics.drawString(font, "职业 " + group.professions().size() + " · 天赋 " + group.talents().size(),
                    layout.x() + 10, layout.rowY(row) + 22, 0xA9B6C6);
        }
        graphics.drawCenteredString(font, (page + 1) + " / " + layout.pageCount(groups.size()), Math.round(window().centerX()), layout.footerTop() - 20, UiTheme.T2);
        graphics.drawCenteredString(font, font.plainSubstrByWidth(status, layout.width()), Math.round(window().centerX()), window().bottom() - 16, UiTheme.GOLD);
    }

    @Override protected boolean contentScrolled(double mouseX, double mouseY, double delta) {
        if (delta != 0) { page += delta < 0 ? 1 : -1; rebuild(); return true; }
        return false;
    }
    @Override protected boolean contentKeyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_PAGE_UP || key == GLFW.GLFW_KEY_PAGE_DOWN) {
            page += key == GLFW.GLFW_KEY_PAGE_UP ? -1 : 1; rebuild(); return true;
        }
        return false;
    }
    @Override public void onClose() { minecraft.setScreen(parent); }
}
