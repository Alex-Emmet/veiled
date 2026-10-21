package net.methanium.veiled.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;

public final class VeiledServerConnection {
    private static final String ADDRESS = "veiled.methanium.net";

    private VeiledServerConnection() {}

    public static void join(Screen parent) {
        Minecraft client = Minecraft.getInstance();
        if (!client.allowsMultiplayer()) return;

        ServerData server = new ServerData("Veiled", ADDRESS, ServerData.Type.OTHER);
        ConnectScreen.startConnecting(parent, client, ServerAddress.parseString(ADDRESS), server, false, null);
    }
}
