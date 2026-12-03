package net.methanium.veiled.client.atmosphere;

import java.util.HexFormat;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.mixin.client.reflection.ReflectionSpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

public final class MaterialSpritePixels {
    private MaterialSpritePixels() {}

    public static int[] copy(TextureAtlasSprite sprite) {
        return ((ReflectionSpriteContents) sprite.contents()).veiled$originalPixels().getPixels();
    }

    public static String identity(int[] pixels) {
        var digest = PackageHashes.sha256Digest();
        for (int pixel : pixels) {
            digest.update((byte) (pixel >>> 24));
            digest.update((byte) (pixel >>> 16));
            digest.update((byte) (pixel >>> 8));
            digest.update((byte) pixel);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
