package net.methanium.veiled.mixin.client.atmosphere;

import com.mojang.blaze3d.platform.NativeImage;
import net.methanium.veiled.client.atmosphere.scene.ActorTextureRevisions;
import net.minecraft.client.renderer.texture.ReloadableTexture;
import net.minecraft.client.renderer.texture.SimpleTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ReloadableTexture.class)
abstract class ActorResourceTextureMixin {
    @Inject(method = "doLoad", at = @At("RETURN"))
    private void veiled$publishActorTexture(NativeImage image, CallbackInfo callback) {
        var owner = (ReloadableTexture) (Object) this;
        if (owner.getClass() == SimpleTexture.class) ActorTextureRevisions.committed(owner.getTexture());
    }
}
