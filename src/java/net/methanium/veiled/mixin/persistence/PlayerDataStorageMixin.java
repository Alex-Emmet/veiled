package net.methanium.veiled.mixin.persistence;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.io.File;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.server.connection.DetachedPlayerTag;
import net.methanium.veiled.server.connection.MinecraftPlayerDataFiles;
import net.methanium.veiled.server.connection.MinecraftPlayerDataSave;
import net.methanium.veiled.server.connection.PlayerPersistenceCoordinator;
import net.methanium.veiled.server.connection.PlayerPersistenceCoordinator.PlayerSaveReceipt;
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
    @Unique private final Map<Object, Long> veiled$generations = new WeakHashMap<>();
    @Unique private long veiled$nextGeneration;
    @Unique private PlayerPersistenceCoordinator veiled$coordinator;

    @Override
    public synchronized PlayerPersistenceCoordinator veiled$persistence() {
        if (veiled$coordinator == null) veiled$coordinator = MinecraftPlayerDataFiles.coordinator(playerDir.toPath());
        return veiled$coordinator;
    }

    @Override
    public long veiled$connectionGeneration(ServerPlayer player) {
        if (!player.level().getServer().isSameThread()) throw new IllegalStateException("Player save requires the server thread");
        Object connection = player.connection == null ? player : player.connection;
        return veiled$generations.computeIfAbsent(connection, ignored -> ++veiled$nextGeneration);
    }

    @Override
    public Optional<PlayerSaveReceipt> veiled$submit(ServerPlayer player, SavePurpose purpose) {
        long generation = veiled$connectionGeneration(player);
        try (var reporter = new ProblemReporter.ScopedCollector(player.problemPath(), Veiled.LOGGER)) {
            var output = TagValueOutput.createWithContext(reporter, player.registryAccess());
            player.saveWithoutId(output);
            return veiled$persistence().submit(new DetachedPlayerTag(player.getUUID(), output.buildResult()), generation, purpose);
        }
    }

    @Inject(method = "save", at = @At("HEAD"), cancellable = true)
    private void veiled$submitVanillaSave(Player player, CallbackInfo ci) {
        ci.cancel();
        try {
            var serverPlayer = (ServerPlayer) player;
            boolean finalSave = serverPlayer.hasDisconnected() || serverPlayer.level().getServer().isStopped();
            if (veiled$submit(serverPlayer, finalSave ? SavePurpose.FINAL : SavePurpose.VANILLA).isEmpty()) {
                if (finalSave) Veiled.LOGGER.error("Final player save capacity exhausted for {}", player.getPlainTextName());
                else Veiled.LOGGER.warn("Player save capacity exhausted for {}", player.getPlainTextName());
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
