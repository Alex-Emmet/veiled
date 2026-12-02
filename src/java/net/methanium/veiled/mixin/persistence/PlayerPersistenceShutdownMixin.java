package net.methanium.veiled.mixin.persistence;

import java.util.concurrent.CompletionException;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.server.connection.MinecraftPlayerDataSave;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
public abstract class PlayerPersistenceShutdownMixin {
    @Inject(method = "stopServer", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/storage/LevelStorageSource$LevelStorageAccess;close()V"))
    private void veiled$drainPlayerDataBeforeUnlock(CallbackInfo ci) {
        var server = (MinecraftServer) (Object) this;
        if (server.getPlayerList() == null) return;
        try {
            MinecraftPlayerDataSave.forServer(server).veiled$persistence().drain().toCompletableFuture().join();
        } catch (CompletionException failure) {
            Veiled.LOGGER.error("Player persistence did not settle before shutdown", failure.getCause());
        }
    }
}
