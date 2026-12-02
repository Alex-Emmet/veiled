package net.methanium.veiled.server;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.world.api.RuntimeCreation;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.lobby.PublicLobbyRuntime;
import net.minecraft.server.level.ServerPlayer;

public final class MapWorldTestFixture {
    private MapWorldTestFixture() {}

    static CompletableFuture<RuntimeMap> prepare(GameManager manager, String id, UUID owner, int radius) {
        return manager.worldHost.createNewEditorWorldAsync(id, owner, radius)
            .thenCompose(editor -> manager.worldHost.prepareEditorWorld(editor).thenApply(ignored -> editor));
    }

    static RuntimeCreation offeredMatch(RuntimeMap runtime) {
        return new RuntimeCreation() {
            private final CompletableFuture<Void> settled = CompletableFuture.completedFuture(null);
            private final CompletableFuture<RuntimeMap> offered = CompletableFuture.completedFuture(runtime);

            @Override public String runtimeId() { return runtime == null ? "fixture" : runtime.runtimeId(); }
            @Override public CompletableFuture<RuntimeMap> result() { return offered.copy(); }
            @Override public RuntimeMap take() { return runtime; }
            @Override public void cancel() {}
            @Override public CompletableFuture<Void> workersFinished() { return settled.copy(); }
            @Override public CompletableFuture<Void> quiesced() { return workersFinished(); }
            @Override public CompletableFuture<Void> settled() { return workersFinished(); }
        };
    }

    public static Runnable retainPreview(ServerPlayer player, PublicLobbyRuntime runtime) {
        return ServerRuntime.get(player.level().getServer()).previews().retainAdmittedFixture(player, runtime);
    }
}
