package net.methanium.veiled.mixin.client.atmosphere;

import net.methanium.veiled.client.atmosphere.scene.IrisOpticalScene;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientChunkCache.class)
abstract class ClientOpticalChunkCacheMixin {
    @Shadow @Final private ClientLevel level;

    @Inject(method = "onLightUpdate", at = @At("HEAD"))
    private void veiled$invalidateLight(LightLayer layer, SectionPos section, CallbackInfo callback) {
        IrisOpticalScene.invalidateLightData(level, layer, section.asLong());
    }
}
