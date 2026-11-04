package net.methanium.veiled.network;

import java.util.UUID;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.map.EditorRuntimeRegistry;
import net.methanium.veiled.map.MapEditorListener;
import net.methanium.veiled.map.MapEditorStatus;
import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.network.payload.cartography.MapEditorClosedPayload;
import net.methanium.veiled.network.payload.cartography.MapEditorViewPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class MapEditorViewPublisher implements MapEditorListener {
    private final MinecraftServer server;
    private final EditorRuntimeRegistry runtimes;
    private final java.util.Map<UUID, MapEditorStatus> previous = new java.util.HashMap<>();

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
        previous.remove(administrator);
        ServerPlayer player = server.getPlayerList().getPlayer(administrator);
        if (player != null) ServerPlayNetworking.send(player, new MapEditorClosedPayload(sessionId));
    }

    private void publish(UUID administrator, MapEditorStatus status) {
        ServerPlayer player = server.getPlayerList().getPlayer(administrator);
        RuntimeMap runtime = runtimes.get(administrator);
        if (player == null || runtime == null) return;
        String levelId = runtime.level().dimension().identifier().toString();
        var published = net.methanium.veiled.server.ServerRuntime.get(server).maps().get(status.definition().id());
        var view = MapEditorViewProjector.project(status, levelId, published == null
            || !java.util.Objects.equals(published.cartography(), status.definition().cartography()));
        var old = previous.put(administrator, status);
        if (old != null && old.sessionId().equals(status.sessionId()) && old.cartographyRevision() != status.cartographyRevision()
                && old.definition().cartography() != null && status.definition().cartography() != null) {
            var delta = net.methanium.veiled.map.cartography.CartographyDelta.between(old.definition().cartography(), status.definition().cartography());
            byte[] bytes = CartographyDeltaCodec.encode(delta);
            if (bytes != null)
                ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.cartography.CartographyEditorDeltaPayload(
                    status.sessionId(), old.cartographyRevision(), status.cartographyRevision(), bytes));
        }
        ServerPlayNetworking.send(player, new MapEditorViewPayload(view));
    }
}
