package net.methanium.veiled.mixin.client.atmosphere;

import net.methanium.veiled.client.atmosphere.scene.ActorTextureRevisions;
import net.methanium.veiled.client.atmosphere.scene.AnimatedBlockAtlas;
import net.minecraft.client.renderer.texture.TextureManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TextureManager.class)
abstract class ActorTextureReloadMixin {
    @Inject(method = "lambda$reload$2", at = @At("HEAD"))
    private static void veiled$invalidateActorTextures(CallbackInfo callback) {
        ActorTextureRevisions.resourcesReplacing();
        AnimatedBlockAtlas.clear();
    }
}
