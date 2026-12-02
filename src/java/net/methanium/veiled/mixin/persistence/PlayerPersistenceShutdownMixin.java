package net.methanium.veiled.mixin.persistence;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
public abstract class PlayerPersistenceShutdownMixin {
    @Inject(method = "stopServer", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/MinecraftServer;getAllLevels()Ljava/lang/Iterable;", ordinal = 0))
    private void veiled$finishLiveCleanupBeforeWorldClose(CallbackInfo ci) {
        ServerRuntime.finishOwnerThreadStop((MinecraftServer) (Object) this);
    }

    @WrapOperation(method = "stopServer", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/storage/LevelStorageSource$LevelStorageAccess;close()V"))
    private void veiled$ownPrimarySaveClose(LevelStorageAccess storage, Operation<Void> original) {
        ServerRuntime.closePrimarySave((MinecraftServer) (Object) this, storage);
    }
}
