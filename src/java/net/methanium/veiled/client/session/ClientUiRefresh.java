package net.methanium.veiled.client.session;

import net.methanium.veiled.client.*;

import net.methanium.veiled.client.screen.LiveVeiledScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

public final class ClientUiRefresh {
    private static Screen pending;
    private static final java.util.EnumSet<UiDomain> changes = java.util.EnumSet.noneOf(UiDomain.class);
    private ClientUiRefresh() {}

    public static void request(Minecraft client) {
        request(client, java.util.EnumSet.allOf(UiDomain.class));
    }

    public static void request(Minecraft client, java.util.Set<UiDomain> incoming) {
        var active = client.gui.screen();
        if (!(active instanceof LiveVeiledScreen) || incoming.isEmpty()) return;
        if (pending != active) { pending = active; changes.clear(); }
        changes.addAll(incoming);
    }

    public static void flush(Minecraft client) {
        var screen = pending;
        var batch = java.util.Set.copyOf(changes);
        clear();
        if (screen == client.gui.screen() && screen instanceof LiveVeiledScreen live && !batch.isEmpty()) live.refreshFromView(batch);
    }

    public static void clear() { pending = null; changes.clear(); }
}
