package com.gtnllib.gui.widget;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.regex.Pattern;

import org.jetbrains.annotations.NotNull;

import com.cleanroommc.modularui.api.UpOrDown;
import com.cleanroommc.modularui.api.widget.Interactable;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.value.StringValue;
import com.cleanroommc.modularui.widgets.textfield.TextFieldWidget;

public class DecimalEntryWidget extends TextFieldWidget implements IWheelStep<DecimalEntryWidget> {

    private final DoubleSupplier source;
    private final DoubleConsumer save;
    private final double min, max, step, fineStep;
    private final int decimals;
    private double displayed = Double.NaN, reset = Double.NaN;
    private String formatted;
    private final WheelStep wheelStep = new WheelStep();

    public DecimalEntryWidget(DoubleSupplier source, DoubleConsumer save, double min, double max, int decimals,
        double step, double fineStep) {
        this.source = source;
        this.save = save;
        this.min = min;
        this.max = max;
        this.decimals = decimals;
        this.step = step;
        this.fineStep = fineStep;
        setTextAlignment(Alignment.Center);
        setPattern(Pattern.compile((min < 0 ? "-?" : "") + "[0-9]*(?:[.,][0-9]{0," + decimals + "})?"));
        value(new StringValue.Dynamic(this::display, this::commit));
    }

    @Override
    public WheelStep wheelStep() {
        return wheelStep;
    }

    /** Sets the value applied when right-clicking the field. */
    public DecimalEntryWidget resetValue(double reset) {
        this.reset = reset;
        return this;
    }

    @Override
    public @NotNull Result onMousePressed(int mouseButton) {
        if (mouseButton == 1 && !Double.isNaN(reset) && isHovering()) {
            apply(reset);
            setText(display());
            handler.clampCursors();
            Interactable.playButtonClickSound();
            return Result.SUCCESS;
        }
        return super.onMousePressed(mouseButton);
    }

    private String display() {
        double current = source.getAsDouble();
        if (current != displayed) {
            displayed = current;
            formatted = BigDecimal.valueOf(current)
                .setScale(decimals, RoundingMode.HALF_UP)
                .toPlainString();
        }
        return formatted;
    }

    private void commit(String text) {
        String number = text.replace(',', '.');
        if (number.isEmpty() || number.equals("-") || number.equals(".") || number.equals("-.")) return;
        apply(Double.parseDouble(number));
    }

    private void apply(double value) {
        double next = BigDecimal.valueOf(Math.max(min, Math.min(max, value)))
            .setScale(decimals, RoundingMode.HALF_UP)
            .doubleValue();
        if (next != source.getAsDouble()) save.accept(next);
    }

    public void step(int direction) {
        apply(source.getAsDouble() + direction * (Interactable.hasShiftDown() ? fineStep : step));
        setText(display());
        handler.clampCursors();
    }

    @Override
    public boolean onMouseScroll(UpOrDown direction, int amount) {
        return wheelStep.scroll(this, true, direction, sign -> {
            step(sign);
            return true;
        });
    }
}
