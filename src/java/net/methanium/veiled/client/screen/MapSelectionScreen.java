package net.methanium.veiled.client.screen;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientMatchSetupState;
import net.methanium.veiled.network.payload.SelectMatchMapPayload;
import net.methanium.veiled.network.payload.RequestMatchSetupPayload;
import net.methanium.veiled.network.view.MatchSetupMapView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class MapSelectionScreen extends VeiledSubScreen implements MatchSetupViewConsumer, MatchSetupOwnedScreen {
    private int page;
    private int refreshTicks;
    public MapSelectionScreen(Screen back) { super(back, Component.translatable("screen.veiled.map_selection")); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void refreshFromView() { refreshFromMatchSetup(); }
    @Override public void refreshFromMatchSetup() { clearWidgets(); init(); }
    @Override public void tick() {
        super.tick();
        if (++refreshTicks >= net.methanium.veiled.config.VeiledTicks.SECOND) {
            refreshTicks = 0; ClientPlayNetworking.send(new RequestMatchSetupPayload());
        }
    }
    @Override protected void init() {
        var view = ClientMatchSetupState.view();
        if (view == null) return;
        int perPage = Math.max(1, (height - 110) / 30);
        int pages = Math.max(1, (view.maps().size() + perPage - 1) / perPage);
        page = Math.min(page, pages - 1);
        for (int i = page * perPage; i < Math.min(view.maps().size(), (page + 1) * perPage); i++) {
            var map = view.maps().get(i);
            Component label = Component.translatable("screen.veiled.map_selection.option", map.displayName(),
                Component.translatable(map.compatible() ? "screen.veiled.map_selection.compatible" : "screen.veiled.map_selection.incompatible"), map.playerSlots());
            if (map.id().equals(view.selectedMapId())) label = Component.literal("✓ ").append(label);
            var button = addRenderableWidget(Button.builder(label, ignored -> choose(map))
                .bounds(width / 2 - 180, 44 + (i % perPage) * 30, 360, 20).build());
            Component details = Component.translatable("screen.veiled.map_selection.execution_positions", map.executionPositions());
            for (var issue : map.issues()) details = details.copy().append("\n").append(MatchSetupIssueText.message(issue));
            button.setTooltip(Tooltip.create(details));
        }
        if (page > 0) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"),
            ignored -> { page--; refreshFromMatchSetup(); }).bounds(width / 2 - 150, height - 62, 96, 20).build());
        if (page + 1 < pages) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"),
            ignored -> { page++; refreshFromMatchSetup(); }).bounds(width / 2 + 54, height - 62, 96, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> goBack())
            .bounds(width / 2 - 100, height - 34, 200, 20).build());
    }
    private void choose(MatchSetupMapView map) {
        var setup = ClientMatchSetupState.view();
        if (setup == null) return;
        if (setup.overrideCount() == 0 || map.id().equals(setup.selectedMapId())) {
            ClientPlayNetworking.send(new SelectMatchMapPayload(map.id(), false));
        } else minecraft.gui.setScreen(new MapOverrideChoiceScreen(this, map));
    }
}
