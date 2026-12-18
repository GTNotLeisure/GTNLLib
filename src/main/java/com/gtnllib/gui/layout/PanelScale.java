package com.gtnllib.gui.layout;

import java.awt.Rectangle;
import java.util.function.DoubleSupplier;

import com.cleanroommc.modularui.api.layout.IViewportStack;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.widget.sizer.Area;
import com.cleanroommc.modularui.widgets.menu.Menu;

public class PanelScale {

    private PanelScale() {}

    public static float fit(ModularPanel panel, double requested) {
        Area screen = panel.getScreen()
            .getScreenArea();
        Area area = panel.getArea();
        float fit = Math.min((float) screen.width / area.width, (float) screen.height / area.height);
        return Math.min((float) requested, fit);
    }

    /** Keeps the container and recipe viewer aligned with a centered main panel. */
    public static void bindCentered(ModularPanel panel, DoubleSupplier requested) {
        Rectangle visible = new Rectangle();
        panel.transform((widget, stack) -> {
            float scale = fit(widget, requested.getAsDouble());
            Area area = widget.getArea();
            if (visible.isEmpty()) {
                // MUI registers the untransformed panel for NEI's per-slot checks.
                var viewer = widget.getContext()
                    .getRecipeViewerSettings();
                viewer.removeExclusionArea(widget);
                viewer.addExclusionArea(visible);
            }
            project(visible, area, area, scale);
            widget.getScreen()
                .getScreenWrapper()
                .updateGuiArea(visible);
            scaleAround(stack, scale, area.width / 2f, area.height / 2f);
        });
    }

    /** Exclude the menu contents, since their parent panel spans the entire screen. */
    public static void bindMenu(Menu<?> menu, DoubleSupplier requested) {
        ModularPanel panel = menu.getPanel();
        var viewer = menu.getContext()
            .getRecipeViewerSettings();
        Rectangle visible = new Rectangle();
        viewer.addExclusionArea(visible);
        panel.onCloseAction(() -> viewer.removeExclusionArea(visible));
        panel.transform((widget, stack) -> {
            ModularPanel main = widget.getScreen()
                .getMainPanel();
            float scale = fit(main, requested.getAsDouble());
            project(visible, menu.getArea(), main.getArea(), scale);
            centered(widget, stack, scale);
        });
    }

    private static void project(Rectangle visible, Area area, Area main, float scale) {
        float cx = main.x + main.width / 2f, cy = main.y + main.height / 2f;
        int x = (int) Math.floor(cx + (area.x - cx) * scale);
        int y = (int) Math.floor(cy + (area.y - cy) * scale);
        int right = (int) Math.ceil(cx + (area.x + area.width - cx) * scale);
        int bottom = (int) Math.ceil(cy + (area.y + area.height - cy) * scale);
        visible.setBounds(x, y, right - x, bottom - y);
    }

    public static void centered(ModularPanel panel, IViewportStack stack, double requested) {
        ModularPanel main = panel.getScreen()
            .getMainPanel();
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
