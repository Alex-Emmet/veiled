package net.methanium.veiled.mixin.client.presentation;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(TitleScreen.class)
public abstract class VeiledTitleBackgroundMixin {
    @Unique
    private static final Identifier VEILED_BACKGROUND = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/title/background.png");

    // TitleScreen draws the panorama directly, outside extractBackground, even during fade-in.
    @Redirect(method = "extractRenderState", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/gui/screens/TitleScreen;extractPanorama(Lnet/minecraft/client/gui/GuiGraphicsExtractor;F)V"))
    private void veiled$renderBackground(TitleScreen screen, GuiGraphicsExtractor graphics, float delta) {
        var texture = Minecraft.getInstance().getTextureManager().getTexture(VEILED_BACKGROUND).getTexture();
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        if (width <= 0 || height <= 0) return;

        float scale = Math.max((float) width / texture.getWidth(0), (float) height / texture.getHeight(0));
        float uSpan = width / (scale * texture.getWidth(0));
        float vSpan = height / (scale * texture.getHeight(0));
        graphics.blit(VEILED_BACKGROUND, 0, 0, width, height,
            (1 - uSpan) / 2, (1 + uSpan) / 2, (1 - vSpan) / 2, (1 + vSpan) / 2);
    }

    @Inject(method = "realmsNotificationsEnabled", at = @At("HEAD"), cancellable = true)
    private void veiled$hideRealmsNotifications(CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(false);
    }
}
