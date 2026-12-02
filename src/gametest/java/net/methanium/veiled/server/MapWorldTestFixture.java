package net.methanium.veiled.server;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.lobby.PublicLobbyRuntime;
import net.minecraft.server.level.ServerPlayer;

public final class MapWorldTestFixture {
    private MapWorldTestFixture() {}

    static CompletableFuture<RuntimeMap> prepare(GameManager manager, String id, UUID owner, int radius) {
        return manager.worldHost.createNewEditorWorldAsync(id, owner, radius)
            .thenCompose(editor -> manager.worldHost.prepareEditorWorld(editor).thenApply(ignored -> editor));
    }

    public static Runnable retainPreview(ServerPlayer player, PublicLobbyRuntime runtime) {
        return ServerRuntime.get(player.level().getServer()).previews().retainAdmittedFixture(player, runtime);
    }
}
