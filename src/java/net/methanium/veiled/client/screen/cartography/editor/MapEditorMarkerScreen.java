package net.methanium.veiled.client.screen.cartography.editor;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.editor.*;

import java.util.Locale;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class MapEditorMarkerScreen extends Screen {
    private final MapEditorScreen editor;
    private String query = "";
    private int page;
    private long revision;

    MapEditorMarkerScreen(MapEditorScreen editor) {
        super(Component.translatable("screen.veiled.map_editor.select_marker"));
        this.editor = editor;
    }

    @Override protected void init() {
        var view = ClientMapEditorState.view();
        if (view == null) { onClose(); return; }
        revision = view.viewRevision();
        int x = width / 2 - 150;
        EditBox search = new EditBox(font, x, 32, 300, 20,
            Component.translatable("screen.veiled.map_editor.search_markers"));
        search.setHint(Component.translatable("screen.veiled.map_editor.search_markers"));
        search.setValue(query);
        addRenderableWidget(search);
        search.setResponder(value -> {
            query = value;
            page = 0;
            int cursor = search.getCursorPosition();
            clearWidgets(); init();
            if (getFocused() instanceof EditBox box) box.setCursorPosition(cursor);
        });
        var matches = editor.choices().stream()
            .filter(choice -> choice.label().getString().toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT)))
            .toList();
        int perPage = Math.max(1, (height - 132) / 24);
        int pages = Math.max(1, (matches.size() + perPage - 1) / perPage);
        page = Math.min(page, pages - 1);
        for (int index = page * perPage; index < Math.min(matches.size(), (page + 1) * perPage); index++) {
            var choice = matches.get(index);
            Component label = Component.literal(choice.target().equals(ClientMapEditorState.selectedTarget()) ? "> " : "")
                .append(choice.label()).append(" · ").append(Component.translatable(choice.region() == null
                    ? "screen.veiled.map_editor.missing" : "screen.veiled.map_editor.placed"));
            addRenderableWidget(Button.builder(label, button -> {
                ClientMapEditorState.select(choice.target());
                clearWidgets(); init();
            }).bounds(x, 62 + (index % perPage) * 24, 300, 20).build());
        }
        Button previous = addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"), button -> {
            page--; clearWidgets(); init();
        }).bounds(x, height - 58, 145, 20).build());
        previous.active = page > 0;
        Button next = addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"), button -> {
            page++; clearWidgets(); init();
        }).bounds(x + 155, height - 58, 145, 20).build());
        next.active = page + 1 < pages;
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), button -> onClose())
            .bounds(x, height - 32, 300, 20).build());
        setFocused(search);
    }

    @Override public void tick() {
        var view = ClientMapEditorState.view();
        if (view == null) minecraft.gui.setScreen(null);
        else if (view.viewRevision() != revision) {
            int cursor = getFocused() instanceof EditBox box ? box.getCursorPosition() : query.length();
            clearWidgets(); init();
            if (getFocused() instanceof EditBox box) box.setCursorPosition(cursor);
        }
    }

    @Override public void onClose() { minecraft.gui.setScreen(ClientMapEditorState.view() == null ? null : editor); }
    @Override public boolean isPauseScreen() { return false; }

    @Override public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics,
            int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);
    }
}
