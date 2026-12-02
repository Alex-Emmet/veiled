package net.methanium.veiled.client.atmosphere.scene;

import org.lwjgl.opengl.GL45C;

public final class OpticalPixelUnpack implements AutoCloseable {
    private static final int[] FIELDS = {GL45C.GL_UNPACK_ALIGNMENT, GL45C.GL_UNPACK_ROW_LENGTH,
        GL45C.GL_UNPACK_IMAGE_HEIGHT, GL45C.GL_UNPACK_SKIP_ROWS, GL45C.GL_UNPACK_SKIP_PIXELS,
        GL45C.GL_UNPACK_SKIP_IMAGES, GL45C.GL_UNPACK_SWAP_BYTES};
    private final int previousBuffer = GL45C.glGetInteger(GL45C.GL_PIXEL_UNPACK_BUFFER_BINDING);
    private final int[] previousFields = new int[FIELDS.length];

    public OpticalPixelUnpack() {
        GL45C.glBindBuffer(GL45C.GL_PIXEL_UNPACK_BUFFER, 0);
        for (int i = 0; i < FIELDS.length; i++) {
            previousFields[i] = GL45C.glGetInteger(FIELDS[i]);
            GL45C.glPixelStorei(FIELDS[i], i == 0 ? 4 : 0);
        }
    }

    @Override public void close() {
        for (int i = 0; i < FIELDS.length; i++) {
            GL45C.glPixelStorei(FIELDS[i], previousFields[i]);
        }
        GL45C.glBindBuffer(GL45C.GL_PIXEL_UNPACK_BUFFER, previousBuffer);
    }
}
