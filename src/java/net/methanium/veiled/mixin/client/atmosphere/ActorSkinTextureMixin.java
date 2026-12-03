package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.methanium.veiled.client.atmosphere.scene.ActorTextureRevisions;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.SkinTextureDownloader;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(SkinTextureDownloader.class)
abstract class ActorSkinTextureMixin {
    @WrapOperation(method = "lambda$registerTextureInManager$0", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/client/renderer/texture/TextureManager;register(Lnet/minecraft/resources/Identifier;Lnet/minecraft/client/renderer/texture/AbstractTexture;)V"))
    private void veiled$publishSkinTexture(TextureManager manager, Identifier id, AbstractTexture texture, Operation<Void> register) {
        register.call(manager, id, texture);
        ActorTextureRevisions.committed(texture.getTexture());
    }
}
