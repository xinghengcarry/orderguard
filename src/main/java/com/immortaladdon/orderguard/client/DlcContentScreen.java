package com.immortaladdon.orderguard.client;

import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.table.Baseline;
import com.immortaladdon.orderguard.content.*;
import com.immortaladdon.orderguard.sort.*;
import com.tearhpi.uikit.layout.UiRect;
import com.tearhpi.uikit.theme.UiTheme;
import com.tearhpi.uikit.widget.UiButton;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** 所有实际 DLC 职业均可见；只有服务端回复后才更新按钮状态。 */
public final class DlcContentScreen extends OrderGuardScreen {
    private final Screen parent;
    private List<DlcGroup> groups = List.of();
    private int page, rows, revision = -1, poll;
    private boolean loaded, pending;
    private String status = "正在读取主机开关…";
    public DlcContentScreen(Screen parent) { super("DLC 内容开关"); this.parent = parent; }
    @Override protected void beforeLayout() {
        if (!loaded) {
            loaded = true;
            try {
                var snapshots = OrderGuard.sortSnapshots();
                groups = DlcOrder.ordered(DlcCatalog.from(snapshots, Baseline.of("profession"), Baseline.of("talent")),
                        snapshots.get("profession").keys()).stream().filter(group -> !group.professions().isEmpty()).toList();
            }
            catch (RuntimeException failure) { status = "无法读取 DLC 职业，请检查日志"; OrderGuardMod.LOG.error("[序衡] 内容列表读取失败", failure); }
            request();
        }
    }
    @Override protected void layout(UiRect window) { rows = Math.max(1, (window.h() - 160) / 54); rebuild(); }
    private int pages() { return Math.max(1, (groups.size() + rows - 1) / rows); }
    private void request() {
        if (minecraft.player == null || minecraft.getConnection() == null) { status = "进入世界后可管理内容开关"; return; }
        if (!ContentNet.present(minecraft.getConnection().getConnection())) { status = "主机需要安装序衡 0.3.1 内容开关"; return; }
        ContentNet.query();
    }
    private void rebuild() {
        clearWidgets();
        UiRect w = window(); int left = w.x() + 12, panel = w.w() - 24;
        page = Math.max(0, Math.min(page, pages() - 1));
        button(left, w.y() + 36, 82, "职业／天赋排序", this::onClose);
        button(left + 88, w.y() + 36, 76, "职业", () -> {}).active = false;
        button(left + 170, w.y() + 36, 60, "玩法", () -> minecraft.setScreen(new DlcGameplayScreen(this, parent)));
        boolean writable = ContentClientState.loaded && ContentClientState.editable && ContentClientState.available && !pending && minecraft.level != null;
        for (int row = 0; row < rows && page * rows + row < groups.size(); row++) {
            DlcGroup group = groups.get(page * rows + row);
            int y = w.y() + 90 + row * 54;
            boolean wholeOff = ContentClientState.state.disabled(group.id(), ContentCategory.ALL);
            UiButton whole = button(left + panel - 74, y, 74, wholeOff ? "启用职业" : "关闭职业", () -> change(group, ContentCategory.ALL, wholeOff));
            whole.active = writable;
            whole.setTooltip(Tooltip.create(Component.literal("关闭职业选择、天赋获取及已接入的新玩法触发；保留已取得内容与持续效果。")));
            for (int i = 0; i < 3; i++) {
                ContentCategory kind = ContentCategory.values()[i + 1];
                boolean off = ContentClientState.state.disabled(group.id(), kind), supported = ContentOwners.supported(group.id(), kind);
                boolean noWeapons = kind == ContentCategory.WEAPON && ContentOwners.noWeapons(group.id());
                UiButton toggle = button(left + i * 72, y + 24, 68, supported ? kind.title + (off ? "：关闭" : "：开启") : noWeapons ? "无独立武器" : kind.title + "未接入", () -> change(group, kind, off));
                toggle.active = writable && supported;
                toggle.setTooltip(Tooltip.create(Component.literal(supported ? "改变当前世界的" + kind.title + "获取或新触发；保留已取得内容" : noWeapons ? "已核对当前 DLC：没有独立武器池；职业技能通过事件开关管理" : "该 DLC 尚未提供已核验的归属／玩法门禁")));
            }
        }
        int navigation = w.bottom() - 68;
        button(left, navigation, 48, "上一页", () -> { page--; rebuild(); }).active = page > 0;
        button(left + panel - 48, navigation, 48, "下一页", () -> { page++; rebuild(); }).active = page + 1 < pages();
        button(left + panel - 68, w.bottom() - 42, 68, "返回排序", this::onClose);
        button(left, w.bottom() - 42, 68, "刷新状态", this::request);
    }
    private void change(DlcGroup group, ContentCategory kind, boolean enabled) {
        pending = true; poll = 0; status = "等待主机应用…";
        ContentNet.change(group.id(), kind, enabled); rebuild();
    }
    @Override public void tick() {
        super.tick();
        if (revision != ContentClientState.revision) {
            revision = ContentClientState.revision; pending = false;
            if (!ContentClientState.available && ContentClientState.loaded) status = ContentClientState.message.isEmpty() ? "主机缺少可用的 DCR 内容开关" : ContentClientState.message;
            else if (!ContentClientState.editable && ContentClientState.loaded) status = "当前为只读状态，需要主机或管理员权限";
            else if (!ContentClientState.message.isEmpty()) status = ContentClientState.message;
            else if (ContentClientState.loaded) status = "点击开关立即应用；已取得内容与持续效果保留";
            rebuild();
        }
        if (++poll % 40 == 0 && minecraft.level != null) request();
        if (pending && poll > 100) { pending = false; status = "主机未回复，请刷新状态"; rebuild(); }
    }
    @Override protected void renderContent(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        UiRect w = window();
        heading(graphics, "主机／管理员可修改当前世界；其他玩家只读");
        graphics.drawString(font, "本体职业不参与禁用 · DLC 职业可单独管理", w.x() + 12, w.y() + 78, UiTheme.GOLD);
        for (int row = 0; row < rows && page * rows + row < groups.size(); row++) {
            DlcGroup group = groups.get(page * rows + row);
            professionIcon(graphics, group, w.x() + 12, w.y() + 90 + row * 54, 20);
            graphics.drawString(font, font.plainSubstrByWidth(group.title(), w.w() - 130), w.x() + 36, w.y() + 96 + row * 54, UiTheme.T1);
        }
        graphics.drawCenteredString(font, (page + 1) + " / " + pages(), Math.round(w.centerX()), w.bottom() - 61, UiTheme.T2);
        graphics.drawCenteredString(font, font.plainSubstrByWidth(status, w.w() - 24), Math.round(w.centerX()), w.bottom() - 16, UiTheme.GOLD);
    }
    @Override protected boolean contentScrolled(double x, double y, double delta) { if (delta == 0) return false; page += delta < 0 ? 1 : -1; rebuild(); return true; }
    @Override protected boolean contentKeyPressed(int key, int scan, int modifiers) {
        if (key != GLFW.GLFW_KEY_PAGE_UP && key != GLFW.GLFW_KEY_PAGE_DOWN) return false;
        page += key == GLFW.GLFW_KEY_PAGE_UP ? -1 : 1; rebuild(); return true;
    }
    @Override public void onClose() { minecraft.setScreen(parent); }
    @Override public boolean isPauseScreen() { return false; }
}
