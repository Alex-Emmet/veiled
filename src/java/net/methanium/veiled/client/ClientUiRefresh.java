package net.methanium.veiled.client;

import net.methanium.veiled.client.screen.LiveVeiledScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

final class ClientUiRefresh {
    private static Screen pending;
    private ClientUiRefresh() {}

    static void request(Minecraft client) {
        if (client.gui.screen() instanceof LiveVeiledScreen) pending = client.gui.screen();
    }

    static void flush(Minecraft client) {
        var screen = pending;
        pending = null;
        if (screen == client.gui.screen() && screen instanceof LiveVeiledScreen live) live.refreshFromView();
    }

    static void clear() { pending = null; }
}
