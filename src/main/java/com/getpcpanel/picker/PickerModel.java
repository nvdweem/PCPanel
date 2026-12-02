package com.getpcpanel.picker;

import java.util.List;

/**
 * What a picker window shows: a title, a line of help above the list, the rows to choose from and the row highlighted
 * when it opens.
 */
public record PickerModel(String title, String hint, List<Item> items, int highlight) {
    public PickerModel {
        items = List.copyOf(items);
        highlight = items.isEmpty() ? -1 : Math.clamp(highlight, 0, items.size() - 1);
    }

    /**
     * One row.
     *
     * @param label  what the row is called
     * @param detail a short note shown beside it ("Playing"), blank for none
     * @param marked whether the row is already chosen (shown with a check mark)
     */
    public record Item(String label, String detail, boolean marked) {
    }
}
