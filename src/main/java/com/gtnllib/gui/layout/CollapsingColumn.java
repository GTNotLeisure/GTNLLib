package com.gtnllib.gui.layout;

import com.cleanroommc.modularui.api.GuiAxis;
import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.widgets.layout.Flow;

public class CollapsingColumn extends Flow {

    public CollapsingColumn() {
        super(GuiAxis.Y);
        crossAxisAlignment(Alignment.CrossAxis.START);
        collapseDisabledChild();
    }

    @Override
    public void onChildChangeEnabled(IWidget child, boolean enabled) {
        // Flow updates relative offsets only. A resize also updates absolute positions of nested controls.
        scheduleResize();
    }
}
