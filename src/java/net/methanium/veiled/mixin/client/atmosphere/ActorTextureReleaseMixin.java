package net.methanium.veiled.mixin.client.atmosphere;

import com.mojang.renderpearl.api.textures.GpuTexture;
import net.methanium.veiled.client.atmosphere.scene.ActorTextureRevisions;
import net.minecraft.client.renderer.texture.AbstractTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractTexture.class)
abstract class ActorTextureReleaseMixin {
    @Shadow protected GpuTexture texture;

    @Inject(method = "releaseTextures", at = @At("HEAD"))
    private void veiled$forgetActorTexture(CallbackInfo callback) {
        if (texture != null) ActorTextureRevisions.closed(texture);
    }
}
