package net.methanium.veiled.gametest.mixin;

import java.nio.file.Path;
import net.methanium.veiled.infrastructure.world.runtime.PlayerDataRecoveryClientGameTest;
import net.methanium.veiled.server.connection.DetachedPlayerTag;
import net.methanium.veiled.server.connection.MinecraftPlayerDataFiles;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = MinecraftPlayerDataFiles.class, remap = false)
abstract class PlayerDataWriterProbe {
    @Inject(method = "write", at = @At("HEAD"))
    private static void veiled$holdWriter(Path directory, DetachedPlayerTag data, CallbackInfo ci) {
        PlayerDataRecoveryClientGameTest.beforeWrite(directory);
    }
}
