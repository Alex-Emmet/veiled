package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.textures.GpuTexture;
import net.methanium.veiled.client.atmosphere.scene.ActorTextureRevisions;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(DynamicTexture.class)
abstract class ActorDynamicTextureMixin {
    @WrapOperation(method = "upload", at = @At(value = "INVOKE", target =
        "Lcom/mojang/renderpearl/api/commands/CommandEncoder;writeToTexture(Lcom/mojang/renderpearl/api/textures/GpuTexture;Lcom/mojang/blaze3d/platform/NativeImage;)V"))
    private void veiled$uploadActorTexture(CommandEncoder encoder, GpuTexture texture, NativeImage image, Operation<Void> upload) {
        boolean owned = ActorTextureRevisions.beginUpload(texture);
        upload.call(encoder, texture, image);
        if (owned) ActorTextureRevisions.committed(texture);
    }
}
