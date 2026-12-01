package com.immortaladdon.orderguard.client;

import com.tearhpi.uikit.layout.UiRect;
import com.tearhpi.uikit.render.UiPaint;
import com.tearhpi.uikit.screen.UiScreen;
import com.tearhpi.uikit.theme.UiTheme;
import com.tearhpi.uikit.widget.UiButton;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import com.immortaladdon.orderguard.sort.DlcGroup;
import com.tearhpi.immortal.profession.Profession;
import java.util.HashMap;
import java.util.Map;

/** 直接复用核心窗口、模糊背景、动画、控件与 GUI 缩放。 */
public abstract class OrderGuardScreen extends UiScreen {
    private static final Map<String, ResourceLocation> ICONS = new HashMap<>();
    protected OrderGuardScreen(String title) { super(Component.literal(title)); }
    protected UiButton button(int x, int y, int width, String label, Runnable action) {
        UiButton button = new UiButton(x, y, Component.literal(label), UiButton.Variant.GLASS, UiButton.Size.M, action);
        button.setWidth(width);
        return addRenderableWidget(button);
    }
    protected void heading(GuiGraphics graphics, String subtitle) {
        UiRect w = window();
        UiPaint.stroke(graphics, w, UiTheme.R_WINDOW, 1.0f, 0x66FFD166);
        graphics.drawString(font, title, w.x() + 12, w.y() + 13, UiTheme.accent());
        graphics.drawString(font, font.plainSubstrByWidth(subtitle, w.w() - 24), w.x() + 12, w.y() + 64, UiTheme.T2);
    }
    protected void professionIcon(GuiGraphics graphics, DlcGroup group, int x, int y, int size) {
        if (group.professions().isEmpty()) return;
        String id = group.professions().get(0);
        ResourceLocation icon = ICONS.get(id);
        if (icon == null) for (Profession profession : Profession.values()) if (profession.name().equals(id)) {
            icon = new ResourceLocation("immortal", "textures/gui/profession/icons/" + profession.icon + ".png");
            ICONS.put(id, icon); break;
        }
        if (icon != null) graphics.blit(icon, x, y, 0, 0, size, size, size, size);
    }
}
