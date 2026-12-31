package com.gtnllib.gui.widget;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Consumer;

import net.minecraft.client.Minecraft;

import com.gtnllib.GTNLLib;

public class SearchResults<T> {

    private final BiFunction<String, List<T>, CompletableFuture<List<T>>> filter;
    private final Consumer<List<T>> display;
    private final Consumer<T> choose;
    private final SearchInputWidget input;
    private String query = "";
    private List<T> options = List.of(), visible = List.of();
    private CompletableFuture<List<T>> pending;
    private int submitted = -1;

    public SearchResults(String hint, BiFunction<String, List<T>, CompletableFuture<List<T>>> filter,
        Consumer<List<T>> display, Consumer<T> choose) {
        this.filter = filter;
        this.display = display;
        this.choose = choose;
        input = new SearchInputWidget(hint, () -> query, text -> {
            if (query.equals(text)) return;
            query = text;
            refresh();
        }).onSubmit(this::submit);
    }

    public SearchInputWidget input() {
        return input;
    }

    public String query() {
        return query;
    }

    public List<T> visible() {
        return pending == null ? visible : List.of();
    }

    public boolean pending() {
        return pending != null;
    }

    public void options(List<T> options) {
        this.options = List.copyOf(options);
        refresh();
    }

    public void cancel() {
        if (pending != null) pending.cancel(false);
        pending = null;
        submitted = -1;
    }

    public void refresh() {
        cancel();
        if (query.isEmpty()) {
            visible = options;
            display.accept(visible);
            return;
        }
        CompletableFuture<List<T>> request = filter.apply(query, options);
        pending = request;
        request.whenComplete((values, failure) -> {
            if (request.isCancelled()) return;
            Minecraft.getMinecraft()
                .func_152344_a(() -> {
                    if (pending != request) return;
                    pending = null;
                    if (!input.isValid()) return;
                    if (failure != null) GTNLLib.LOG.error("Failed to filter menu options", failure);
                    visible = failure == null ? values : List.of();
                    display.accept(visible);
                    if (submitted >= 0 && input.isFocused() && input.areAncestorsEnabled()) submit(submitted);
                });
        });
    }

    private void submit() {
        submit(0);
    }

    public void submit(int index) {
        if (query.isEmpty() || index < 0) return;
        submitted = pending == null ? -1 : index;
        if (pending == null && index < visible.size()) select(visible.get(index));
    }

    public boolean select(T value) {
        if (pending != null || !visible.contains(value) || !input.isValid() || !input.areAncestorsEnabled())
            return false;
        input.getContext()
            .removeFocus();
        choose.accept(value);
        return true;
    }
}
