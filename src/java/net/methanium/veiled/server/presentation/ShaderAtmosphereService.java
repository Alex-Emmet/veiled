package net.methanium.veiled.server.presentation;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.atmosphere.ShaderAtmospherePayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class ShaderAtmosphereService {
    private final MinecraftServer server;
    private final Path path;
    private final WorldIoExecutor io = new WorldIoExecutor("Veiled-Atmosphere-IO", 1);
    private ShaderAtmospherePayload current = ShaderAtmospherePayload.DEFAULT;
    private CompletableFuture<ShaderAtmospherePayload> loading;
    private CompletableFuture<Void> drain;
    private long revision;

    public ShaderAtmosphereService(MinecraftServer server, Path path) {
        this.server = server;
        this.path = path;
    }

    public void bootstrap() {
        requireOwner();
        long expectedRevision = revision;
        prepare().whenComplete((payload, failure) -> server.execute(() -> {
            if (drain != null || revision != expectedRevision) return;
            if (failure != null) {
                Veiled.LOGGER.warn("Retaining shader atmosphere after bootstrap preparation failed", failure);
                return;
            }
            publish(payload);
        }));
    }

    public CompletableFuture<ShaderAtmospherePayload> prepare() {
        requireOwner();
        if (drain != null) return CompletableFuture.failedFuture(new IllegalStateException("Atmosphere service closed"));
        if (loading == null || loading.isDone()) loading = io.supply(() -> ShaderAtmosphereConfig.read(path));
        return loading.copy();
    }

    public void sendTo(ServerPlayer player) {
        requireOwner();
        if (drain == null) current.sendTo(player);
    }

    public void publish(ShaderAtmospherePayload payload) {
        requireOwner();
        if (drain != null) throw new IllegalStateException("Atmosphere service closed");
        current = payload;
        revision++;
        server.getPlayerList().getPlayers().forEach(current::sendTo);
    }

    public CompletableFuture<Void> close() {
        requireOwner();
        if (drain == null) {
            revision++;
            loading = null;
            drain = io.drain();
        }
        return drain;
    }

    private void requireOwner() {
        if (!server.isSameThread()) throw new IllegalStateException("Atmosphere service requires the server thread");
    }
}
