package net.methanium.veiled.mixin.persistence;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.io.File;
import java.util.Map;
import java.util.Optional;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.mixin.hosting.HostingCommonConnectionAccess;
import net.minecraft.network.Connection;
import net.methanium.veiled.server.connection.DetachedPlayerTag;
import net.methanium.veiled.server.connection.MinecraftPlayerDataFiles;
import net.methanium.veiled.server.connection.MinecraftPlayerDataSave;
import net.methanium.veiled.server.connection.PlayerPersistenceCoordinator;
import net.methanium.veiled.server.connection.PlayerPersistenceCoordinator.PlayerSaveReceipt;
import net.methanium.veiled.server.connection.PlayerFinalCapture;
import net.methanium.veiled.server.connection.PlayerPersistenceCoordinator.SavePurpose;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.PlayerDataStorage;
import net.minecraft.world.level.storage.TagValueOutput;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerDataStorage.class)
public abstract class PlayerDataStorageMixin implements MinecraftPlayerDataSave {
    @Shadow @Final private File playerDir;
    @Unique private final Map<Connection, PlayerFinalCapture> veiled$connections = new IdentityHashMap<>();
    @Unique private final Map<PlayerFinalCapture, ServerPlayer> veiled$pending = new IdentityHashMap<>();
    @Unique private long veiled$nextGeneration;
    @Unique private long veiled$nextCaptureRetry;
    @Unique private PlayerPersistenceCoordinator veiled$coordinator;

    @Override
    public synchronized PlayerPersistenceCoordinator veiled$persistence() {
        if (veiled$coordinator == null) veiled$coordinator = MinecraftPlayerDataFiles.coordinator(playerDir.toPath());
        return veiled$coordinator;
    }

    @Override
    public synchronized boolean veiled$reserve(Connection connection, UUID playerId, int supportedPlayers) {
        if (veiled$connections.containsKey(connection)) return true;
        var reservation = veiled$persistence().tryReserve(playerId, ++veiled$nextGeneration, supportedPlayers);
        if (reservation.isEmpty()) return false;
        veiled$connections.put(connection, new PlayerFinalCapture(reservation.orElseThrow()));
        return true;
    }

    @Override
    public synchronized boolean veiled$claimCapture(Connection connection) {
        var capture = veiled$connections.get(connection);
        return capture != null && veiled$persistence().claimCapture(capture.reservation());
    }

    @Override
    public synchronized void veiled$placed(Connection connection) {
        var capture = veiled$connections.get(connection);
        if (capture == null) throw new IllegalStateException("Player entered without a final save reservation");
        capture.placed = true;
    }

    @Override
    public synchronized void veiled$cancelUnplaced(Connection connection) {
        var capture = veiled$connections.get(connection);
        if (capture != null && !capture.placed) {
            veiled$connections.remove(connection);
            veiled$persistence().sealCapture(capture.reservation());
        }
    }

    @Override
    public void veiled$removing(ServerPlayer player) {
        var capture = veiled$capture(player);
        if (capture != null) capture.removing = true;
    }

    @Override
    public synchronized void veiled$removed(ServerPlayer player) {
        var capture = veiled$connections.remove(veiled$connection(player));
        if (capture != null) veiled$persistence().sealCapture(capture.reservation());
    }

    @Override
    public boolean veiled$advanceFinalCaptures() {
        if (veiled$pending.isEmpty()) return true;
        long now = System.nanoTime();
        if (veiled$nextCaptureRetry != 0 && now - veiled$nextCaptureRetry < 0) return false;
        veiled$nextCaptureRetry = now + java.util.concurrent.TimeUnit.SECONDS.toNanos(1);
        for (var entry : List.copyOf(veiled$pending.entrySet())) {
            veiled$submitFinal(entry.getKey(), entry.getValue());
        }
        return veiled$pending.isEmpty();
    }

    @Override
    public void veiled$captureShutdownPlayers(List<ServerPlayer> players) {
        for (var player : players) {
            var capture = veiled$capture(player);
            if (capture != null) veiled$submitFinal(capture, player);
        }
    }

    @Override
    public synchronized void veiled$sealFinalCaptures() {
        for (var capture : veiled$connections.values()) veiled$persistence().sealCapture(capture.reservation());
        veiled$connections.clear();
    }

    @Unique
    private static Connection veiled$connection(ServerPlayer player) {
        return player.connection == null ? null : ((HostingCommonConnectionAccess) player.connection).veiled$connection();
    }

    @Unique
    private synchronized PlayerFinalCapture veiled$capture(ServerPlayer player) {
        if (!player.level().getServer().isSameThread()) throw new IllegalStateException("Player save requires the server thread");
        return veiled$connections.get(veiled$connection(player));
    }

    @Override
    public long veiled$connectionGeneration(ServerPlayer player) {
        var capture = veiled$capture(player);
        if (capture == null) throw new IllegalStateException("Player has no save reservation");
        return capture.reservation().generation();
    }

    @Override
    public Optional<PlayerSaveReceipt> veiled$submit(ServerPlayer player, SavePurpose purpose) {
        long generation = veiled$connectionGeneration(player);
        return veiled$persistence().submit(veiled$snapshot(player), generation, purpose);
    }

    @Unique
    private static DetachedPlayerTag veiled$snapshot(ServerPlayer player) {
        try (var reporter = new ProblemReporter.ScopedCollector(player.problemPath(), Veiled.LOGGER)) {
            var output = TagValueOutput.createWithContext(reporter, player.registryAccess());
            player.saveWithoutId(output);
            return new DetachedPlayerTag(player.getUUID(), output.buildResult());
        }
    }

    @Unique
    private void veiled$submitFinal(PlayerFinalCapture capture, ServerPlayer player) {
        final DetachedPlayerTag snapshot;
        boolean firstAttempt = veiled$pending.put(capture, player) == null;
        try {
            snapshot = veiled$snapshot(player);
        } catch (RuntimeException failure) {
            veiled$persistence().captureFailed(capture.reservation(), failure);
            if (firstAttempt) Veiled.LOGGER.error("Final player capture is still pending for {}", player.getUUID(), failure);
            return;
        }
        veiled$persistence().submitFinal(capture.reservation(), snapshot);
        veiled$pending.remove(capture);
    }

    @Inject(method = "save", at = @At("HEAD"), cancellable = true)
    private void veiled$submitVanillaSave(Player player, CallbackInfo ci) {
        ci.cancel();
        try {
            var serverPlayer = (ServerPlayer) player;
            var capture = veiled$capture(serverPlayer);
            if (capture == null) throw new IllegalStateException("Player has no save reservation");
            if (capture.removing || serverPlayer.hasDisconnected() || serverPlayer.level().getServer().isStopped()) {
                veiled$submitFinal(capture, serverPlayer);
            } else if (veiled$submit(serverPlayer, SavePurpose.VANILLA).isEmpty()) {
                Veiled.LOGGER.warn("Player save capacity exhausted for {}", player.getPlainTextName());
            }
        } catch (RuntimeException failure) {
            Veiled.LOGGER.warn("Failed to capture player data for {}", player.getPlainTextName(), failure);
        }
    }

    @WrapOperation(method = "load(Lnet/minecraft/server/players/NameAndId;)Ljava/util/Optional;", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/storage/PlayerDataStorage;load(Lnet/minecraft/server/players/NameAndId;Ljava/lang/String;)Ljava/util/Optional;",
        ordinal = 0))
    private Optional<CompoundTag> veiled$loadLatest(PlayerDataStorage storage, NameAndId identity, String suffix,
            Operation<Optional<CompoundTag>> original) {
        return veiled$persistence().latestForLoad(identity.id()).map(DetachedPlayerTag::copyForLoad)
            .or(() -> original.call(storage, identity, suffix));
    }

    @Inject(method = "load(Lnet/minecraft/server/players/NameAndId;)Ljava/util/Optional;", at = @At("HEAD"))
    private void veiled$beforeLoad(NameAndId identity, CallbackInfoReturnable<Optional<CompoundTag>> cir) {
        Veiled.LOGGER.debug("[LOGIN] PlayerDataStorage.load BEGIN {}", identity);
    }

    @Inject(method = "load(Lnet/minecraft/server/players/NameAndId;)Ljava/util/Optional;", at = @At("RETURN"))
    private void veiled$afterLoad(NameAndId identity, CallbackInfoReturnable<Optional<CompoundTag>> cir) {
        Veiled.LOGGER.debug("[LOGIN] PlayerDataStorage.load END {} present={}", identity, cir.getReturnValue().isPresent());
    }
}
