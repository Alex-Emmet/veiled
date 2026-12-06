package net.methanium.veiled.client.atmosphere.scene;

import com.mojang.renderpearl.api.textures.GpuTexture;
import it.unimi.dsi.fastutil.objects.Reference2LongOpenHashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;

public final class AnimatedBlockAtlas {
    private static final List<Identifier> ANIMATION_SHADERS = List.of(
        Identifier.withDefaultNamespace("shaders/core/animate_sprite.vsh"),
        Identifier.withDefaultNamespace("shaders/core/animate_sprite_blit.fsh"),
        Identifier.withDefaultNamespace("shaders/core/animate_sprite_interpolate.fsh"),
        Identifier.withDefaultNamespace("shaders/include/animation_sprite.glsl"));
    private static final Map<TextureAtlasSprite, SpriteContents.AnimationState> sprites = new IdentityHashMap<>();
    private static final Reference2LongOpenHashMap<SpriteContents.AnimationState> revisions = new Reference2LongOpenHashMap<>();
    private static GpuTexture atlas;
    private static Thread owner;
    private static long revision;

    private AnimatedBlockAtlas() {}

    public static void clear() {
        atlas = null;
        owner = null;
        sprites.clear();
        revisions.clear();
    }

    public static void track(TextureAtlasSprite sprite, SpriteContents.AnimationState state) {
        sprites.put(sprite, state);
    }

    public static void drawn(SpriteContents.AnimationState state) {
        if (!sprites.isEmpty()) revisions.put(state, revision = Math.incrementExact(revision));
    }

    public static void publish(GpuTexture texture) {
        var resources = Minecraft.getInstance().getResourceManager();
        for (var shader : ANIMATION_SHADERS) {
            var resource = resources.getResource(shader).orElse(null);
            if (resource == null || !resource.sourcePackId().equals("vanilla")) {
                clear();
                return;
            }
        }

        atlas = texture;
        owner = Thread.currentThread();
    }

    static long current(GpuTexture texture, TextureAtlasSprite sprite) {
        if (Thread.currentThread() != owner || texture != atlas || texture.isClosed()) return 0;

        return revisions.getLong(sprites.get(sprite));
    }

    static long current(TextureAtlasSprite sprite) {
        return atlas == null ? 0 : current(atlas, sprite);
    }
}
