package net.methanium.veiled.client.atmosphere;

import java.util.List;
import java.util.function.LongConsumer;
import net.methanium.veiled.client.atmosphere.scene.OpticalPixelUnpack;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL45C;

public final class LanternSourceTexture implements AutoCloseable {
    private static final int SOURCE_TEXELS = RendererContract.LANTERN_SOURCE_TEXELS;
    public static final long MAX_UPLOAD_BYTES = 16L * (1 + SOURCE_TEXELS * RendererContract.LANTERN_SOURCE_CAPACITY);

    private final int texture;
    private int generation;

    private LanternSourceTexture(int texture) {
        this.texture = texture;
    }

    public static LanternSourceTexture allocate() {
        int texture = GL45C.glCreateTextures(GL45C.GL_TEXTURE_2D);
        if (texture == 0) return null;

        GL45C.glTextureStorage2D(texture, 1, GL45C.GL_RGBA32UI, 1 + SOURCE_TEXELS * RendererContract.LANTERN_SOURCE_CAPACITY, 1);
        GL45C.glTextureParameteri(texture, GL45C.GL_TEXTURE_MIN_FILTER, GL45C.GL_NEAREST);
        GL45C.glTextureParameteri(texture, GL45C.GL_TEXTURE_MAG_FILTER, GL45C.GL_NEAREST);
        return new LanternSourceTexture(texture);
    }

    boolean upload(List<ClientLanternFrame.Source> sources, Vec3 camera, boolean changed, LongConsumer submitted) {
        int[] rows = new int[sources.size() * SOURCE_TEXELS * 4];
        for (int i = 0; i < sources.size(); i++) {
            var source = sources.get(i);
            var position = source.point().subtract(camera);
            int offset = i * SOURCE_TEXELS * 4;
            rows[offset] = Float.floatToRawIntBits((float) position.x);
            rows[offset + 1] = Float.floatToRawIntBits((float) position.y);
            rows[offset + 2] = Float.floatToRawIntBits((float) position.z);
            rows[offset + 3] = Float.floatToRawIntBits(1.0f / source.count());
            var proxy = source.proxy();
            rows[offset + 4] = proxy == null ? 0 : proxy.getX();
            rows[offset + 5] = proxy == null ? Integer.MIN_VALUE : proxy.getY();
            rows[offset + 6] = proxy == null ? 0 : proxy.getZ();
            rows[offset + 7] = source.first() | source.count() << 5 | source.selfHand() << 10;
            var handle = source.grant().handle();
            long high = handle.getMostSignificantBits();
            long low = handle.getLeastSignificantBits();
            rows[offset + 8] = (int) (high >>> 32);
            rows[offset + 9] = (int) high;
            rows[offset + 10] = (int) (low >>> 32);
            rows[offset + 11] = (int) low;
        }

        if (GL45C.glGetError() != GL45C.GL_NO_ERROR) return false;

        try (var unpack = new OpticalPixelUnpack()) {
            GL45C.glTextureSubImage2D(texture, 0, 1, 0, sources.size() * SOURCE_TEXELS, 1,
                GL45C.GL_RGBA_INTEGER, GL45C.GL_UNSIGNED_INT, rows);
            if (submitted != null) submitted.accept((long) rows.length * Integer.BYTES);
            if (GL45C.glGetError() != GL45C.GL_NO_ERROR) return false;

            int next = changed ? Math.max(1, generation + 1) : generation;
            GL45C.glTextureSubImage2D(texture, 0, 0, 0, 1, 1,
                GL45C.GL_RGBA_INTEGER, GL45C.GL_UNSIGNED_INT, new int[] {next, sources.size(), 0, 0});
            if (submitted != null) submitted.accept(4L * Integer.BYTES);
            if (GL45C.glGetError() != GL45C.GL_NO_ERROR) return false;

            generation = next;
            return true;
        }
    }

    public int texture() { return texture; }
    public int generation() { return generation; }

    @Override public void close() {
        GL45C.glDeleteTextures(texture);
    }
}
