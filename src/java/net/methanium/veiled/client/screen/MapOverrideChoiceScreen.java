package net.methanium.veiled.client.screen;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientMatchSetupState;
import net.methanium.veiled.network.payload.setup.SelectMatchMapPayload;
import net.methanium.veiled.network.view.MatchSetupMapView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class MapOverrideChoiceScreen extends SetupScreen {
    private final MatchSetupMapView map;
    public MapOverrideChoiceScreen(Screen back, MatchSetupMapView map) {
        super(back, Component.translatable("screen.veiled.map_selection.overrides.title")); this.map = map;
    }
    @Override public void refreshFromView() { clearWidgets(); init(); }
    @Override protected void init() {
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_selection.overrides.keep"),
             ignored -> select(false)).bounds(SetupLayout.left(width), 88, SetupLayout.contentWidth(width), 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_selection.overrides.defaults", map.displayName()),
             ignored -> select(true)).bounds(SetupLayout.left(width), 116, SetupLayout.contentWidth(width), 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), ignored -> goBack())
            .bounds(SetupLayout.left(width), SetupLayout.footerY(height), SetupLayout.contentWidth(width), 20).build());
    }
    private void select(boolean clear) { ClientPlayNetworking.send(new SelectMatchMapPayload(map.id(), clear)); goBack(); }
    @Override public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        var setup = ClientMatchSetupState.view();
        if (setup != null) {
            int y = 40;
            for (var line : font.split(Component.translatable("screen.veiled.map_selection.overrides.message", setup.overrideCount()), SetupLayout.contentWidth(width))) {
                graphics.text(font, line, SetupLayout.left(width), y, 0xFFFFFFFF, false); y += font.lineHeight + 2;
            }
        }
    }
}
