package net.methanium.veiled.client.screen.cartography.editor;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.editor.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import com.mojang.blaze3d.platform.InputConstants;

import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.MapEditorTools;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

final class MapOverviewScreen extends Screen {
    private final MapEditorScreen editor;
    private Button go;

    MapOverviewScreen(MapEditorScreen editor) {
        super(Component.translatable("screen.veiled.map_editor.overview"));
        this.editor = editor;
    }

    private UiRect bounds() { return new UiRect(12, 32, width - 12, height - 66); }

    @Override protected void init() {
        int w = Math.min(300, width - 24), x = (width - w) / 2;
        go = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.teleport"), ignored -> {
            MapEditorTools.send(new MapEditorAction.Goto(ClientMapEditorState.selectedTarget()));
            minecraft.gui.setScreen(null);
        }).bounds(x, height - 30, (w - 6) / 2, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(x + (w + 6) / 2, height - 30, (w - 6) / 2, 20).build());
    }

    @Override public void tick() {
        if (ClientMapEditorState.view() == null) minecraft.gui.setScreen(null);
        else go.active = editor.choices().stream().anyMatch(choice -> choice.target().equals(ClientMapEditorState.selectedTarget()) && choice.region() != null);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        var view = ClientMapEditorState.view();
        if (view != null && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            var choices = editor.choices();
            var target = MapOverviewRenderer.targetAt(choices, MapOverviewProjection.fit(view.playArea(), choices, bounds()), event.x(), event.y());
            if (target != null) { ClientMapEditorState.select(target); return true; }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);
        var view = ClientMapEditorState.view();
        if (view == null) return;
        var choices = editor.choices();
        MapOverviewRenderer.render(graphics, view, choices, MapOverviewProjection.fit(view.playArea(), choices, bounds()), mouseX, mouseY);
        var missing = choices.stream().filter(choice -> choice.region() == null).map(choice -> choice.label().getString()).toList();
        var text = Component.translatable("screen.veiled.map_editor.missing_markers", String.join(", ", missing));
        graphics.text(font, font.substrByWidth(text, width - 24).getString(), 12, height - 58, 0xFFFFAA88, false);
        if (mouseY >= height - 60 && mouseY < height - 34) graphics.setTooltipForNextFrame(font, text, mouseX, mouseY);
    }
    @Override public void onClose() { minecraft.gui.setScreen(ClientMapEditorState.view() == null ? null : editor); }
    @Override public boolean isPauseScreen() { return false; }
}
