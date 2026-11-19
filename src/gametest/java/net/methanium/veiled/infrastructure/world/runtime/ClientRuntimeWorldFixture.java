package net.methanium.veiled.infrastructure.world.runtime;

import net.methanium.veiled.infrastructure.world.RuntimeBackendGameTestFixture;
import java.nio.file.Path;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.runtime.MinecraftDynamicDimensionBackend;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

@SuppressWarnings("UnstableApiUsage")
public record ClientRuntimeWorldFixture(UUID playerId, ServerPlayer player, String id, Path root,
        MinecraftDynamicDimensionBackend backend, ServerLevel runtime) {
    public static UUID waitForPlayer(ClientGameTestContext context) {
        context.waitFor(client -> client.player != null);
        return context.computeOnClient(client -> client.player.getUUID());
    }

    public static ClientRuntimeWorldFixture create(MinecraftServer server, UUID playerId, String prefix) {
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (player == null) throw new AssertionError("GameTest player is absent from the server");
        String id = prefix + UUID.randomUUID().toString().replace("-", "");
        Path root = RuntimeBackendGameTestFixture.root(id);
        var backend = RuntimeBackendGameTestFixture.backend(server, root);
        var runtime = backend.cloneWorld(new WorldSource.Generated("minecraft:overworld"), id);
        return new ClientRuntimeWorldFixture(playerId, player, id, root, backend, runtime);
    }
}
