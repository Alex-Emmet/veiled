package net.methanium.veiled.mixin.client.reflection;

import net.methanium.veiled.client.atmosphere.reflection.ReflectionControlAtlas;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TextureAtlas.class)
@SuppressWarnings("deprecation")
abstract class ReflectionTextureAtlasMixin {
    @Shadow @Final private Identifier location;

    @Inject(method = "clearTextureData", at = @At("HEAD"))
    private void veiled$clearControlSprites(CallbackInfo callback) {
        if (TextureAtlas.LOCATION_BLOCKS.equals(location)) ReflectionControlAtlas.clear();
    }

    @Inject(method = "upload", at = @At("RETURN"))
    private void veiled$publishControlSprites(SpriteLoader.Preparations preparations, CallbackInfo callback) {
        if (TextureAtlas.LOCATION_BLOCKS.equals(location)) {
            ReflectionControlAtlas.publish(preparations, ((TextureAtlas) (Object) this).getTexture());
        }
    }
}
