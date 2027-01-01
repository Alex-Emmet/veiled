package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.client.screen.widgets.UiRect;

public interface RoomBookPage {
    void build(BookUi ui, UiRect page);
    /** Closes a field or detail view. Returns false when the page is already at its start. */
    default boolean back() { return false; }
    default boolean submit() { return false; }
    default String arrows() { return "page"; }
    default void close() {}
}
