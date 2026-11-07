package net.methanium.veiled.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;

public final class VeiledServerConnection {
    private VeiledServerConnection() {}

    public static void join(Screen parent) {
        Minecraft client = Minecraft.getInstance();
        if (!client.allowsMultiplayer()) return;

        String address=net.methanium.veiled.client.hosting.PrivateHosting.configuration().publicServerAddress();
        ServerData server = new ServerData("Veiled", address, ServerData.Type.OTHER);
        ConnectScreen.startConnecting(parent, client, ServerAddress.parseString(address), server, false, null);
    }
    public static void joinEndpoint(Screen parent,String displayName,java.net.InetSocketAddress endpoint) {
        Minecraft client=Minecraft.getInstance();
        if (!client.allowsMultiplayer()) return;
        if (endpoint.isUnresolved() || endpoint.getPort()<1 || endpoint.getAddress().isAnyLocalAddress()) throw new IllegalArgumentException("A concrete game endpoint is required");
        String literal=endpoint.getAddress().getHostAddress();
        String address=(literal.contains(":")?"["+literal+"]":literal)+":"+endpoint.getPort();
        var server=new ServerData(displayName,address,ServerData.Type.OTHER);
        ConnectScreen.startConnecting(parent,client,ServerAddress.parseString(address),server,false,null);
    }
}
