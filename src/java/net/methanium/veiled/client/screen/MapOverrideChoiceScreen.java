package net.methanium.veiled.client.screen;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientMatchSetupState;
import net.methanium.veiled.network.payload.SelectMatchMapPayload;
import net.methanium.veiled.network.view.MatchSetupMapView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class MapOverrideChoiceScreen extends VeiledSubScreen implements MatchSetupOwnedScreen {
    private final MatchSetupMapView map;
    public MapOverrideChoiceScreen(Screen back, MatchSetupMapView map) {
        super(back, Component.translatable("screen.veiled.map_selection.overrides.title")); this.map = map;
    }
    @Override public void refreshFromView() { clearWidgets(); init(); }
    @Override protected void init() {
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_selection.overrides.keep"),
            ignored -> select(false)).bounds(width / 2 - 150, 88, 300, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_selection.overrides.defaults", map.displayName()),
            ignored -> select(true)).bounds(width / 2 - 150, 116, 300, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), ignored -> goBack())
            .bounds(width / 2 - 100, height - 34, 200, 20).build());
    }
    private void select(boolean clear) { ClientPlayNetworking.send(new SelectMatchMapPayload(map.id(), clear)); goBack(); }
    @Override public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        var setup = ClientMatchSetupState.view();
        if (setup != null) graphics.text(font, Component.translatable("screen.veiled.map_selection.overrides.message", setup.overrideCount()),
            width / 2 - 150, 54, 0xFFFFFFFF, false);
    }
}
