package com.gtnllib.gui.widget;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Consumer;

import com.cleanroommc.modularui.widget.ParentWidget;
import com.gtnllib.gui.theme.AE2Theme;
import com.gtnllib.gui.widget.IconRowList.Row;

/**
 * Combines a fixed search field with a separately scrolling icon list. Only the results scroll when the
 * player browses matches.
 */
public class SearchableIconList<T> extends ParentWidget<SearchableIconList<T>> {

    public static final int HEADER = AE2Theme.TEXT_FIELD_HEIGHT + 2;
    private final IconRowList list;
    private final SearchResults<T> results;
    private final BiFunction<T, Runnable, Row> row;
    private final String empty;
    private List<Row> rows = List.of();
    private String displayedQuery;

    public SearchableIconList(String hint, String empty, BiFunction<String, List<T>, CompletableFuture<List<T>>> filter,
        Consumer<T> choose, BiFunction<T, Runnable, Row> row) {
        this.empty = empty;
        this.row = row;
        results = new SearchResults<>(hint, filter, this::display, choose);
        list = new IconRowList(() -> rows).reuseRows()
            .smoothScroll()
            .scrollLabels(true)
            .readyWhen(() -> !results.pending());
        child(
            results.input()
                .widthRel(1f)
                .height(AE2Theme.TEXT_FIELD_HEIGHT));
        child(
            list.widthRel(1f)
                .top(HEADER)
                .bottom(0));
    }

    public void options(List<T> options) {
        results.options(options);
    }

    public void clearQuery() {
        results.input()
            .clearQuery();
    }

    private void display(List<T> values) {
        List<Row> next = new ArrayList<>(values.size());
        for (T value : values) next.add(
            row.apply(value, () -> results.select(value))
                .withKey(value));
        if (next.isEmpty()) next.add(Row.header(empty));
        rows = next;
        if (!results.query()
            .equals(displayedQuery)) {
            displayedQuery = results.query();
            list.scrollToTop();
            if (displayedQuery.isEmpty()) list.revealSelected();
        }
    }

    @Override
    public void dispose() {
        results.cancel();
        super.dispose();
    }
}
