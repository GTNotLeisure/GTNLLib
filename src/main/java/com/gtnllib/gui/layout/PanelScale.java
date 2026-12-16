package com.gtnllib.gui.layout;

import java.awt.Rectangle;
import java.util.function.DoubleSupplier;

import com.cleanroommc.modularui.api.layout.IViewportStack;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.widget.sizer.Area;

public class PanelScale {

    private PanelScale() {}

    public static float fit(ModularPanel panel, double requested) {
        Area screen = panel.getScreen().getScreenArea();
        Area area = panel.getArea();
        float fit = Math.min((float) screen.width / area.width, (float) screen.height / area.height);
        return Math.min((float) requested, fit);
    }

    /** Keeps the container and recipe viewer aligned with a centered main panel. */
    public static void bindCentered(ModularPanel panel, DoubleSupplier requested) {
        Rectangle visible = new Rectangle();
        panel.transform((widget, stack) -> centered(widget, stack, requested.getAsDouble()));
        panel.onUpdateListener(widget -> {
            Area area = widget.getArea();
            float scale = fit(widget, requested.getAsDouble());
            int width = Math.round(area.width * scale), height = Math.round(area.height * scale);
            visible.setBounds(area.x + (area.width - width) / 2, area.y + (area.height - height) / 2, width, height);
            widget.getScreen().getScreenWrapper().updateGuiArea(visible);
        }, true);
    }

    public static void centered(ModularPanel panel, IViewportStack stack, double requested) {
        ModularPanel main = panel.getScreen().getMainPanel();
        Area bounds = main.getArea();
        scaleAround(
            stack,
            fit(main, requested),
            bounds.x + bounds.width / 2f - panel.getArea().x,
            bounds.y + bounds.height / 2f - panel.getArea().y);
    }

    public static void scaleAround(IViewportStack stack, float scale, float x, float y) {
        if (scale == 1f) return;
        stack.translate(x, y);
        stack.scale(scale, scale);
        stack.translate(-x, -y);
    }
}
