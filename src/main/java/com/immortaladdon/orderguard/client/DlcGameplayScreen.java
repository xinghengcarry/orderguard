package com.immortaladdon.orderguard.client;

import com.immortaladdon.orderguard.gameplay.GameplayClientState;
import com.immortaladdon.orderguard.gameplay.GameplayNet;
import com.immortaladdon.orderguard.gameplay.GameplayService;
import com.tearhpi.uikit.layout.UiRect;
import com.tearhpi.uikit.theme.UiTheme;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

final class DlcGameplayScreen extends OrderGuardScreen {
    private static final int LIST_TOP = 66;
    private static final int ROW_HEIGHT = 26;
    private final Screen professions;
    private final Screen sorting;
    private GameplayNet.Snapshot snapshot;
    private List<Group> groups = List.of();
    private Group detail;
    private int page;
    private int overviewPage;
    private int rowsPerPage;
    private boolean singleFooter;
    private int pendingTicks;
    private int refreshTicks;
    private String status = "正在读取主机玩法";

    private record Group(GameplayService.ProviderRow provider, List<GameplayService.Row> features) { }

    DlcGameplayScreen(Screen professions, Screen sorting) {
        super("DLC 内容开关");
        this.professions = professions;
        this.sorting = sorting;
    }

    @Override protected void beforeLayout() {
        adopt(GameplayClientState.snapshot());
        request();
    }

    @Override protected void layout(UiRect window) {
        singleFooter = window.w() >= 340;
        rebuild();
    }

    private int navigationY(UiRect window) { return window.bottom() - (singleFooter ? 46 : 68); }

    private void request() {
        var listener = minecraft.getConnection();
        if (minecraft.player == null || listener == null) status = "进入世界后可管理玩法";
        else if (!GameplayNet.present(listener.getConnection())) status = "主机尚未提供玩法开关";
        else {
            GameplayNet.query();
            if (snapshot != null) status = status(snapshot);
        }
    }

    private void adopt(GameplayNet.Snapshot snapshot) {
        this.snapshot = snapshot;
        if (snapshot == null) {
            groups = List.of();
            detail = null;
            return;
        }
        var features = new LinkedHashMap<String, List<GameplayService.Row>>();
        for (var row : snapshot.rows()) {
            int separator = row.id().indexOf(':');
            if (separator > 0) features.computeIfAbsent(row.id().substring(0, separator), key -> new ArrayList<>()).add(row);
        }
        var providers = snapshot.providers();
        if (providers.isEmpty()) {
            providers = features.entrySet().stream().map(entry -> new GameplayService.ProviderRow(
                    entry.getKey(), entry.getValue().get(0).providerTitle(), true, "")).toList();
        }
        groups = providers.stream().map(provider -> new Group(provider,
                features.getOrDefault(provider.owner(), List.of()))).toList();
        if (detail != null) {
            String owner = detail.provider().owner();
            detail = groups.stream().filter(group -> group.provider().owner().equals(owner)).findFirst().orElse(null);
        }
    }

    private int listTop() { return detail == null ? LIST_TOP : LIST_TOP + 18; }

    private int rowCount() { return detail == null ? groups.size() : detail.features().size(); }

    private int pages() { return Math.max(1, (rowCount() + rowsPerPage - 1) / rowsPerPage); }

    private void rebuild() {
        clearWidgets();
        UiRect w = window();
        int left = w.x() + 12;
        rowsPerPage = Math.max(1, (navigationY(w) - w.y() - listTop() - 8) / ROW_HEIGHT);
        page = Math.max(0, Math.min(page, pages() - 1));
        button(left, w.y() + 36, 82, "职业／天赋排序", () -> minecraft.setScreen(sorting));
        button(left + 88, w.y() + 36, 76, "职业", () -> minecraft.setScreen(professions));
        button(left + 170, w.y() + 36, 60, "玩法", this::onClose).active = detail != null;
        for (int row = 0; row < rowsPerPage && page * rowsPerPage + row < rowCount(); row++) {
            int index = page * rowsPerPage + row;
            int y = w.y() + listTop() + row * ROW_HEIGHT;
            if (detail == null) addGroupButtons(w, y, groups.get(index));
            else addFeatureButton(w, y, detail.features().get(index));
        }
        int navigation = navigationY(w);
        if (pages() > 1) {
            button(left, navigation, 48, "上一页", () -> page(-1)).active = page > 0;
            button(singleFooter ? left + 102 : w.right() - 60, navigation, 48, "下一页", () -> page(1)).active = page + 1 < pages();
        }
        int actions = singleFooter ? navigation : w.bottom() - 42;
        button(singleFooter ? w.right() - 156 : left, actions, 68, "刷新状态", this::request);
        button(w.right() - 80, actions, 68, detail == null ? "返回职业" : "返回玩法", this::onClose);
    }

    private void addGroupButtons(UiRect w, int y, Group group) {
        var provider = group.provider();
        var toggle = button(w.right() - 156, y, 68, provider.enabled() ? "关闭玩法" : "开启玩法",
                () -> change(provider.owner(), !provider.enabled()));
        toggle.active = canChange(provider.blocked()) && !snapshot.providers().isEmpty();
        String help = snapshot.providers().isEmpty() ? "主机版本尚未提供总开关" : provider.enabled()
                ? "一键关闭全部子项，并清理玩家背包中本 DLC 的物品" : "按已保存的子项设置恢复玩法";
        toggle.setTooltip(Tooltip.create(Component.literal(append(help, provider.blocked()))));
        button(w.right() - 80, y, 68, "详细管理", () -> {
            overviewPage = page;
            page = 0;
            detail = group;
            rebuild();
        });
    }

    private void addFeatureButton(UiRect w, int y, GameplayService.Row feature) {
        var toggle = button(w.right() - 86, y, 74, feature.preference() ? "关闭子项" : "开启子项",
                () -> change(feature.id(), !feature.preference()));
        toggle.active = canChange(feature.blocked());
        String description = feature.description();
        if (!feature.parentId().isEmpty()) {
            String parent = detail.features().stream().filter(candidate -> candidate.id().equals(feature.parentId()))
                    .map(GameplayService.Row::title).findFirst().orElse(feature.parentId());
            description = append(description, "随「" + parent + "」生效");
        }
        toggle.setTooltip(Tooltip.create(Component.literal(append(append(description, feature.blocked()), feature.id()))));
    }

    private boolean canChange(String blocked) {
        return pendingTicks == 0 && snapshot.editable() && blocked.isEmpty();
    }

    private static String append(String first, String next) {
        return next.isEmpty() ? first : first.isEmpty() ? next : first + "\n" + next;
    }

    private void change(String id, boolean enabled) {
        pendingTicks = 100;
        status = "等待主机确认";
        GameplayNet.set(id, enabled);
        rebuild();
    }

    private static String status(GameplayNet.Snapshot view) {
        if (!view.message().isEmpty()) return view.message();
        if (view.rows().isEmpty()) return "主机尚无已接入的玩法";
        return view.editable() ? "设置随当前世界保存" : "当前只读 · 由主机或管理员修改";
    }

    @Override public void tick() {
        super.tick();
        var latest = GameplayClientState.snapshot();
        if (latest != snapshot) {
            adopt(latest);
            pendingTicks = 0;
            if (latest != null) status = status(latest);
            rebuild();
        }
        if (pendingTicks > 0 && --pendingTicks == 0) {
            status = "主机回复超时，请刷新状态";
            rebuild();
        }
        if (++refreshTicks == 100) {
            refreshTicks = 0;
            if (pendingTicks == 0 && snapshot != null && snapshot.editable()
                    && snapshot.rows().stream().anyMatch(row -> !row.blocked().isEmpty())) request();
        }
    }

    @Override protected void renderContent(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        UiRect w = window();
        heading(graphics, detail == null ? "" : detail.provider().title() + " · 详细管理");
        for (int row = 0; row < rowsPerPage && page * rowsPerPage + row < rowCount(); row++) {
            int index = page * rowsPerPage + row;
            int y = w.y() + listTop() + row * ROW_HEIGHT;
            if (detail == null) {
                Group group = groups.get(index);
                var provider = group.provider();
                long enabled = group.features().stream().filter(GameplayService.Row::enabled).count();
                String current = provider.enabled() ? "玩法已开启 · " + enabled + "/" + group.features().size() + " 项生效" : "玩法已关闭";
                drawRow(graphics, w, y, w.w() - 176, provider.title(), current, provider.blocked());
            } else {
                var feature = detail.features().get(index);
                String current = feature.enabled() ? "已开启" : "玩法已关闭";
                if (!detail.provider().enabled()) current += " · DLC 总开关关闭";
                else if (!feature.enabled() && feature.preference()) current += " · 上级关闭";
                drawRow(graphics, w, y, w.w() - 106, feature.title(), current, feature.blocked());
            }
        }
        if (pages() > 1) {
            int pageX = singleFooter ? w.x() + 87 : Math.round(w.centerX());
            graphics.drawCenteredString(font, (page + 1) + " / " + pages(), pageX, navigationY(w) + 7, UiTheme.T2);
        }
        graphics.drawCenteredString(font, font.plainSubstrByWidth(status, w.w() - 24), Math.round(w.centerX()), w.bottom() - 16, UiTheme.GOLD);
    }

    private void drawRow(GuiGraphics graphics, UiRect window, int y, int width, String title, String current, String blocked) {
        if (!blocked.isEmpty()) current += " · " + blocked;
        graphics.drawString(font, font.plainSubstrByWidth(title, width), window.x() + 12, y + 1, UiTheme.T1);
        graphics.drawString(font, font.plainSubstrByWidth(current, width), window.x() + 12, y + 13, UiTheme.T2);
    }

    private void page(int delta) { page += delta; rebuild(); }

    @Override protected boolean contentScrolled(double x, double y, double delta) {
        if (delta == 0 || pages() == 1) return false;
        page(delta < 0 ? 1 : -1);
        return true;
    }

    @Override protected boolean contentKeyPressed(int key, int scan, int modifiers) {
        if (key != GLFW.GLFW_KEY_PAGE_UP && key != GLFW.GLFW_KEY_PAGE_DOWN) return false;
        page(key == GLFW.GLFW_KEY_PAGE_UP ? -1 : 1);
        return true;
    }

    @Override public void onClose() {
        if (detail == null) minecraft.setScreen(professions);
        else {
            detail = null;
            page = overviewPage;
            rebuild();
        }
    }

    @Override public boolean isPauseScreen() { return false; }
}
