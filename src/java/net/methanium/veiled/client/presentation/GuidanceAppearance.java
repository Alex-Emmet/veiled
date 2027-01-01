package net.methanium.veiled.client.presentation;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.config.model.BoundaryPresentationSettings;
import net.methanium.veiled.config.persistence.ConfigStore;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.MipmappedTexture;
import net.minecraft.resources.Identifier;

public final class GuidanceAppearance {
    public static final Identifier TEXTURE = Veiled.id("textures/misc/movement_boundary.png");
    public static final BoundaryPresentationSettings SETTINGS = ConfigStore.loadBoundaryPresentationSettings();
    private static boolean textureLoaded;

    private GuidanceAppearance() {}

    public static float phase(BoundaryPresentationSettings settings, float animationSeconds) {
        return settings.reducedMotion() ? 0 : (float) (animationSeconds * settings.textureMotion() % 1);
    }

    /** GLSL's smoothstep, for fades that have to match the guidance shaders. */
    public static double smoothstep(double from, double to, double value) {
        double x = Math.clamp((value - from) / (to - from), 0, 1);
        return x * x * (3 - 2 * x);
    }

    public static void prepareTexture() {
        if (textureLoaded) return;
        // The texture manager reloads this registered mipmapped texture with client resources.
        Minecraft.getInstance().getTextureManager().registerAndLoad(TEXTURE, new MipmappedTexture(TEXTURE, 4));
        textureLoaded = true;
    }
}
