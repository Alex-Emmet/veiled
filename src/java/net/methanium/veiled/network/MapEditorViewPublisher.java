package net.methanium.veiled.network;

import java.util.UUID;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.map.EditorRuntimeRegistry;
import net.methanium.veiled.map.MapEditorListener;
import net.methanium.veiled.map.MapEditorStatus;
import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.network.payload.MapEditorClosedPayload;
import net.methanium.veiled.network.payload.MapEditorViewPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class MapEditorViewPublisher implements MapEditorListener {
    private final MinecraftServer server;
    private final EditorRuntimeRegistry runtimes;

    public MapEditorViewPublisher(MinecraftServer server, EditorRuntimeRegistry runtimes) {
        this.server = server;
        this.runtimes = runtimes;
    }

    @Override
    public void opened(UUID administrator, MapEditorStatus status) {
        publish(administrator, status);
    }

    @Override
    public void changed(UUID administrator, MapEditorStatus status) {
        publish(administrator, status);
    }

    @Override
    public void closed(UUID administrator, UUID sessionId) {
        ServerPlayer player = server.getPlayerList().getPlayer(administrator);
        if (player != null) ServerPlayNetworking.send(player, new MapEditorClosedPayload(sessionId));
    }

    private void publish(UUID administrator, MapEditorStatus status) {
        ServerPlayer player = server.getPlayerList().getPlayer(administrator);
        RuntimeMap runtime = runtimes.get(administrator);
        if (player == null || runtime == null) return;
        String levelId = runtime.level().dimension().identifier().toString();
        var view = MapEditorViewProjector.project(status, levelId);
        ServerPlayNetworking.send(player, new MapEditorViewPayload(view));
    }
}
