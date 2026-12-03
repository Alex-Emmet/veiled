package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import net.methanium.veiled.client.atmosphere.scene.AnimatedBlockAtlas;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TextureAtlas.class)
@SuppressWarnings("deprecation")
abstract class BlockAtlasAnimationMixin {
    @Shadow @Final private Identifier location;

    @Inject(method = "clearTextureData", at = @At("HEAD"))
    private void veiled$clearAnimationRevisions(CallbackInfo callback) {
        if (TextureAtlas.LOCATION_BLOCKS.equals(location)) AnimatedBlockAtlas.clear();
    }

    @WrapOperation(method = "upload", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;createAnimationState(Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;I)Lnet/minecraft/client/renderer/texture/SpriteContents$AnimationState;"))
    private SpriteContents.AnimationState veiled$trackAnimation(TextureAtlasSprite sprite, GpuBufferSlice slice, int stride,
            Operation<SpriteContents.AnimationState> original) {
        var state = original.call(sprite, slice, stride);
        if (state != null && TextureAtlas.LOCATION_BLOCKS.equals(location)) AnimatedBlockAtlas.track(sprite, state);
        return state;
    }

    @WrapOperation(method = "uploadAnimationFrames", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/client/renderer/texture/SpriteContents$AnimationState;drawToAtlas(Lcom/mojang/renderpearl/api/commands/RenderPass;Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;)V"))
    private void veiled$recordAnimationDraw(SpriteContents.AnimationState state, RenderPass pass, GpuBufferSlice slice,
            Operation<Void> original) {
        original.call(state, pass, slice);
        if (TextureAtlas.LOCATION_BLOCKS.equals(location)) AnimatedBlockAtlas.drawn(state);
    }

    @WrapMethod(method = "uploadAnimationFrames")
    private void veiled$discardFailedAnimationUpload(Operation<Void> original) {
        try {
            original.call();
        } catch (RuntimeException | Error failure) {
            if (TextureAtlas.LOCATION_BLOCKS.equals(location)) AnimatedBlockAtlas.clear();
            throw failure;
        }
    }

    @Inject(method = "upload", at = @At("RETURN"))
    private void veiled$publishAnimationRevisions(SpriteLoader.Preparations preparations, CallbackInfo callback) {
        if (TextureAtlas.LOCATION_BLOCKS.equals(location)) {
            AnimatedBlockAtlas.publish(((TextureAtlas) (Object) this).getTexture());
        }
    }
}
