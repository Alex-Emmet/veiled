package net.methanium.veiled.client.hosting;

import net.methanium.veiled.hosting.protocol.admission.AdmissionPolicy;
import net.methanium.veiled.hosting.protocol.session.SharingMode;
import net.methanium.veiled.server.hosting.RoomProfileRepository;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class HostingEntryScreen extends Screen {
    private final Screen parent;
    private boolean requested;
    private boolean loaded;

    public HostingEntryScreen(Screen parent) {
        super(Component.translatable("menu.veiled.host"));
        this.parent = parent;
    }

    @Override protected void init() {
        if (!requested) {
            requested = true;
            var repository = new RoomProfileRepository(PrivateHosting.storageRoot().resolve("profiles")
                .resolve(minecraft.getUser().getProfileId().toString()));
            PrivateHosting.content().supply(() -> repository.list().isEmpty()).whenComplete((empty, failure) ->
                minecraft.execute(() -> {
                    loaded = true;
                    if (minecraft.gui.screen() != this) return;
                    if (failure == null && empty) minecraft.gui.setScreen(new HostCatalogueScreen(parent));
                    else rebuildWidgets();
                }));
        }
        int w = Math.min(200, width - 16), x = (width - w) / 2, y = height / 2 - 34;
        if (loaded) {
            addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.new_room"), b ->
                minecraft.gui.setScreen(new HostCatalogueScreen(this))).bounds(x, y, w, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.resume_room"), b ->
                minecraft.gui.setScreen(new RoomProfilesScreen(this, SharingMode.LAN_ONLY, AdmissionPolicy.HOST_APPROVAL)))
                .bounds(x, y + 24, w, 20).build());
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), b -> onClose())
            .bounds(x, y + 48, w, 20).build());
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        super.extractRenderState(g, x, y, delta);
        g.centeredText(font, title, width / 2, height / 2 - 55, 0xFFFFFFFF);
        if (!loaded) g.centeredText(font, Component.translatable("hosting.veiled.profiles.loading"),
            width / 2, height / 2 - 10, 0xFFFFFFFF);
    }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }
}
