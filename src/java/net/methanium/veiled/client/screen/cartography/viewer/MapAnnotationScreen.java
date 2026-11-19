package net.methanium.veiled.client.screen.cartography.viewer;

import net.methanium.veiled.client.screen.*;

import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class MapAnnotationScreen extends Screen {
    private final Screen back;
    private final String initial;
    private final Consumer<String> save;
    private EditBox text;
    private String draft;
    MapAnnotationScreen(Screen back, String initial, Consumer<String> save) {
        super(Component.translatable("screen.veiled.map.private_note")); this.back = back; this.initial = initial; this.draft = initial; this.save = save;
    }
    @Override protected void init() {
        text = addRenderableWidget(new EditBox(font, width / 2 - 130, height / 2 - 10, 260, 20, title));
        text.setMaxLength(120); text.setValue(draft); text.setResponder(value -> draft = value); setInitialFocus(text);
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map.note_save"), ignored -> { save.accept(text.getValue()); onClose(); })
            .bounds(width / 2 - 130, height / 2 + 18, 126, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), ignored -> onClose()).bounds(width / 2 + 4, height / 2 + 18, 126, 20).build());
        if (!initial.isEmpty()) addRenderableWidget(Button.builder(Component.translatable("screen.veiled.cartography.delete"), ignored -> { save.accept(""); onClose(); })
            .bounds(width / 2 - 63, height / 2 + 44, 126, 20).build());
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int x, int y, float delta) {
        super.extractRenderState(graphics, x, y, delta);
        graphics.centeredText(font, title, width / 2, height / 2 - 42, 0xFFFFFFFF);
        graphics.centeredText(font, Component.translatable("screen.veiled.map.notes_private"), width / 2, height / 2 - 28, 0xFFDCCDA7);
    }
    @Override public void onClose() { minecraft.gui.setScreen(back); }
    @Override public boolean isPauseScreen() { return false; }
}
