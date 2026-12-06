package net.methanium.veiled.client.atmosphere.reflection;

import com.google.common.hash.Hasher;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.backend.opengl.GlTexture;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.atmosphere.ClientShaderHistory;
import net.methanium.veiled.client.atmosphere.MaterialSpritePixels;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.server.packs.resources.ResourceManager;
import org.lwjgl.system.MemoryUtil;

public final class ReflectionControlAtlas {
    private static final int MAX_PIXELS = 262144;
    private static final int MAX_PNG_BYTES = 1048576;
    private static final long PNG_SIGNATURE = 0x89504e470d0a1a0aL;
    private static final Map<SpriteLoader.Preparations, Pixels> PREPARED = Collections.synchronizedMap(new WeakHashMap<>());
    private static Pixels current;
    private static GlTexture texture;
    private static GpuTexture blockAtlas;
    private static int blockAtlasMip;
    private static Runnable albedoListener;
    private static boolean boundBlockAtlas;
    private static boolean uploadFailed;

    private ReflectionControlAtlas() {}

    private record Pixels(int width, int height, float[] values, Map<TextureAtlasSprite, Integer> slots) {}
    private record Control(int slot, TextureAtlasSprite placement, int[] base, int[] pixels, boolean materialMap) {}

    public static void prepare(SpriteLoader.Preparations atlas, ResourceManager manager) {
        try {
            var catalogue = ReflectionSurfaceCatalogue.load();
            var basis = catalogue.basis();
            int width = basis == null ? 4 : basis.width();
            int height = 1 + catalogue.sprites().size();
            int basisHeight = basis == null ? 0 : basis.height();
            var controls = new ArrayList<Control>();
            for (int slot = 0; slot < catalogue.sprites().size(); slot++) {
                var descriptor = catalogue.sprites().get(slot);
                try {
                    var placement = atlas.getSprite(descriptor.base());
                    if (placement == null || placement.isAnimated()) throw new IOException("missing or animated base sprite");
                    if (placement.contents().width() != descriptor.width() || placement.contents().height() != descriptor.height()) {
                        throw new IOException("base-frame dimensions differ");
                    }
                    int[] base = MaterialSpritePixels.copy(placement);
                    if (!descriptor.baseSha256().equals(MaterialSpritePixels.identity(base))) {
                        throw new IOException("base sprite provenance differs");
                    }

                    int topMip = Integer.numberOfTrailingZeros(Math.max(descriptor.width(), descriptor.height()));
                    int columns = 0;
                    for (int level = 0; level <= topMip; level++) columns += Math.max(1, descriptor.width() >> level);
                    int proposedWidth = Math.max(width, columns);
                    int proposedHeight = height + descriptor.height();
                    if (proposedWidth * (proposedHeight + basisHeight) > MAX_PIXELS) {
                        throw new IOException("control atlas capacity exhausted");
                    }

                    int[] pixels = readControl(manager, descriptor);
                    controls.add(new Control(slot, placement, base, pixels, descriptor.materialMap()));
                    width = proposedWidth;
                    height = proposedHeight;
                } catch (IOException | RuntimeException failure) {
                    Veiled.LOGGER.warn("Using matte surface for reflection sprite {}: {}", descriptor.base(), failure.getMessage());
                }
            }
            var data = new float[width * (height + basisHeight) * 4];
            System.arraycopy(catalogue.stamp(), 0, data, 0, 4);
            data[4] = atlas.mipLevel();

            int y = 1 + catalogue.sprites().size();
            var slots = new IdentityHashMap<TextureAtlasSprite, Integer>();
            for (var control : controls) {
                var sprite = control.placement();
                slots.putIfAbsent(sprite, control.slot());
                int offset = (control.slot() + 1) * width * 4;
                data[offset] = sprite.getU0();
                data[offset + 1] = sprite.getV0();
                data[offset + 2] = sprite.getU1();
                data[offset + 3] = sprite.getV1();
                int spriteWidth = sprite.contents().width(), spriteHeight = sprite.contents().height();
                data[offset + 4] = spriteWidth;
                data[offset + 5] = spriteHeight;
                data[offset + 6] = y;
                data[offset + 7] = Integer.numberOfTrailingZeros(Math.max(spriteWidth, spriteHeight));
                ReflectionControlPixels.writeMips(spriteWidth, spriteHeight, control.pixels(), control.base(),
                    data, width, y, control.materialMap());
                y += spriteHeight;
            }
            if (basis != null) {
                data[5] = height;
                data[6] = basis.width();
                data[7] = basis.height();
                for (int row = 0; row < basis.height(); row++) {
                    for (int column = 0; column < basis.width(); column++) {
                        int source = (row * basis.width() + column) * 2;
                        int target = ((height + row) * width + column) * 4;
                        data[target] = basis.values()[source];
                        data[target + 1] = basis.values()[source + 1];
                    }
                }
            }
            PREPARED.put(atlas, new Pixels(width, height + basisHeight, data, Map.copyOf(slots)));
        } catch (IOException | RuntimeException | OutOfMemoryError failure) {
            Veiled.LOGGER.warn("Could not prepare Veiled reflection controls", failure);
        }
    }

    private static int[] readControl(ResourceManager manager, ReflectionSurfaceCatalogue.Sprite descriptor) throws IOException {
        try (var stream = manager.open(descriptor.control())) {
            byte[] bytes = stream.readNBytes(MAX_PNG_BYTES + 1);
            if (bytes.length < 24 || bytes.length > MAX_PNG_BYTES) throw new IOException("control PNG size outside bounds");

            var header = ByteBuffer.wrap(bytes);
            if (header.getLong() != PNG_SIGNATURE || header.getInt() != 13 || header.getInt() != 0x49484452
                    || header.getInt() != descriptor.width() || header.getInt() != descriptor.height()) {
                throw new IOException("control PNG dimensions differ from authored frame");
            }
            if (descriptor.materialMap()) validateMaterialMapEncoding(header);
            try (NativeImage image = NativeImage.read(bytes)) {
                return image.getPixels();
            }
        }
    }

    private static void validateMaterialMapEncoding(ByteBuffer png) throws IOException {
        if (png.remaining() < 9 || png.get() != 8 || png.get() != 6) {
            throw new IOException("material maps require 8-bit RGBA channels");
        }
        png.position(33);
        while (png.remaining() >= 12) {
            int length = png.getInt();
            int type = png.getInt();
            if (length < 0 || length > png.remaining() - 4) throw new IOException("invalid material map PNG chunk");
            if (type == 0x73524742 || type == 0x69434350 || type == 0x63494350
                    || (type == 0x67414D41 && (length != 4 || png.getInt(png.position()) != 100000))) {
                throw new IOException("material maps require linear channel data");
            }
            if (type == 0x49454E44) return;
            png.position(png.position() + length + 4);
        }
        throw new IOException("missing material map PNG terminator");
    }

    public static void clear() {
        var previous = texture;
        texture = null;
        current = null;
        blockAtlas = null;
        blockAtlasMip = 0;
        boundBlockAtlas = false;
        uploadFailed = false;
        if (previous != null) RenderSystem.queueFencedTask(previous::close);
        ClientShaderHistory.invalidate();
    }

    public static void publish(SpriteLoader.Preparations atlas, GpuTexture baseTexture) {
        current = PREPARED.remove(atlas);
        blockAtlas = baseTexture;
        blockAtlasMip = atlas.mipLevel();
    }

    public static int blockAtlasMip() {
        return blockAtlasMip;
    }

    public static int controlSlot(TextureAtlasSprite sprite, GpuTexture baseTexture) {
        return sprite != null && current != null && baseTexture == blockAtlas
            ? current.slots().getOrDefault(sprite, -1) : -1;
    }

    public static int boundBlockAtlas() {
        return boundBlockAtlas ? 1 : 0;
    }

    public static void onAlbedoChanged(Runnable listener) {
        albedoListener = listener;
    }

    public static void bindAlbedo(GpuTexture albedo) {
        boolean matches = blockAtlas != null && albedo == blockAtlas;
        if (boundBlockAtlas == matches) return;
        boundBlockAtlas = matches;
        if (albedoListener != null) albedoListener.run();
    }

    public static int textureId() {
        return texture == null ? 0 : texture.glId();
    }

    public static int addCoverageEvidence(Hasher fingerprint) {
        var data = current;
        if (data == null) return 0;
        fingerprint.putInt(data.width()).putInt(data.height());
        for (float value : data.values()) fingerprint.putFloat(value);
        return data.slots().size();
    }

    public static void uploadIfNeeded() {
        if (texture != null || current == null || uploadFailed) return;

        var device = RenderSystem.getDevice();
        var data = current;
        GpuTexture allocated = null;
        ByteBuffer buffer = null;
        try {
            if (Math.max(data.width(), data.height()) > device.getDeviceInfo().limits().maxTextureSizeForFormat(GpuFormat.RGBA32_FLOAT)) {
                throw new IllegalStateException("reflection atlas exceeds GPU limits");
            }
            allocated = device.createTexture(() -> "Veiled reflection controls",
                GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, GpuFormat.RGBA32_FLOAT,
                data.width(), data.height(), 1, 1);
            if (!(allocated instanceof GlTexture glTexture)) throw new IllegalStateException("reflection sampler requires OpenGL");

            buffer = MemoryUtil.memAlloc(data.values().length * Float.BYTES);
            buffer.asFloatBuffer().put(data.values());
            device.createCommandEncoder().writeToTexture(glTexture, buffer, 0, 0, 0, 0, data.width(), data.height());
            texture = glTexture;
        } catch (RuntimeException | OutOfMemoryError failure) {
            if (allocated != null) RenderSystem.queueFencedTask(allocated::close);
            uploadFailed = true;
            Veiled.LOGGER.warn("Could not upload Veiled reflection controls", failure);
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }
}
