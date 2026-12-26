package com.gtnllib.gui.widget;

import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

import org.jetbrains.annotations.NotNull;
import org.lwjgl.input.Keyboard;

import com.cleanroommc.modularui.api.widget.Interactable;
import com.cleanroommc.modularui.value.StringValue;
import com.cleanroommc.modularui.widgets.textfield.TextFieldWidget;

public class SearchInputWidget extends TextFieldWidget {

    private Runnable submit;
    private IntConsumer navigate;

    public SearchInputWidget(String hint, Supplier<String> query, Consumer<String> change) {
        setMaxLength(256);
        hintText(hint);
        autoUpdateOnChange(true);
        value(new StringValue.Dynamic(query, change));
    }

    public void clearQuery() {
        handler.clear();
        getScrollData().scrollTo(getScrollArea(), 0);
        lastClickTime = 0;
    }

    public SearchInputWidget onSubmit(Runnable submit) {
        this.submit = submit;
        return this;
    }

    public SearchInputWidget onNavigate(IntConsumer navigate) {
        this.navigate = navigate;
        return this;
    }

    @Override
    public @NotNull Result onKeyPressed(char character, int keyCode) {
        if (navigate != null && isFocused()
            && !getText().isEmpty()
            && (keyCode == Keyboard.KEY_DOWN || keyCode == Keyboard.KEY_UP)) {
            navigate.accept(keyCode == Keyboard.KEY_DOWN ? 1 : -1);
            return Result.SUCCESS;
        }
        if (submit != null && isFocused() && (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER)) {
            if (!Keyboard.isRepeatEvent()) submit.run();
            return Result.SUCCESS;
        }
        return super.onKeyPressed(character, keyCode);
    }

    @Override
    public @NotNull Result onMousePressed(int mouseButton) {
        if (mouseButton != 1 || !isHovering()) return super.onMousePressed(mouseButton);
        clearQuery();
        Interactable.playButtonClickSound();
        return Result.SUCCESS;
    }
}
