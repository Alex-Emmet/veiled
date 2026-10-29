package net.methanium.veiled.client.screen;

import java.util.*;
import java.util.function.*;
import net.methanium.veiled.map.cartography.*;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.*;
import net.minecraft.network.chat.Component;

/** Reusable searchable page list for navigation, link destinations and copy sources. */
final class CartographyPageList {
    String search = "";
    int offset;

    void build(UiRect bounds, Font font, CartographyDefinition book, String selected,
            Consumer<AbstractWidget> add, Consumer<String> choose, Runnable rebuild, Runnable create) {
        var filter = new EditBox(font, bounds.left() + 4, bounds.top() + 16, bounds.width() - 8, 18, Component.translatable("screen.veiled.cartography.search_pages"));
        filter.setValue(search); filter.setHint(Component.translatable("screen.veiled.cartography.search_pages"));
        filter.setResponder(value -> { search = value; offset = 0; rebuild.run(); }); add.accept(filter);
        var pages = book.pages().stream().filter(page -> page.displayName().toLowerCase(Locale.ROOT).contains(search.toLowerCase(Locale.ROOT))).toList();
        int rows = Math.max(0, (bounds.height() - (create == null ? 42 : 66)) / 22);
        offset = Math.clamp(offset, 0, Math.max(0, pages.size() - rows));
        for (int i = 0; i < rows && i + offset < pages.size(); i++) {
            var page = pages.get(i + offset);
            String name = (page.id().equals(selected) ? "> " : "") + page.displayName() + (page.id().equals(book.basePageId()) ? " *" : "");
            var button = Button.builder(Component.literal(font.plainSubstrByWidth(name, bounds.width() - 18)), ignored -> choose.accept(page.id()))
                .bounds(bounds.left() + 4, bounds.top() + 38 + i * 22, bounds.width() - 8, 20).build();
            button.active = !page.id().equals(selected);
            button.setTooltip(Tooltip.create(Component.literal(page.displayName()))); add.accept(button);
        }
        if (create != null) add.accept(Button.builder(Component.translatable("screen.veiled.cartography.add_page"), ignored -> create.run())
            .bounds(bounds.left() + 4, bounds.bottom() - 24, bounds.width() - 8, 20).build());
    }
}
