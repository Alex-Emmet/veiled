package net.methanium.veiled.gradle.renderer;

import java.util.Locale;

public enum StorageFormat {
    R16F(2), R32UI(4), RG16F(4), RG32UI(8),
    RGBA8(4), RGBA16F(8), RGBA32UI(16), RGBA32F(16);

    private final int bytesPerTexel;

    StorageFormat(int bytesPerTexel) {
        this.bytesPerTexel = bytesPerTexel;
    }

    public int bytesPerTexel() {
        return bytesPerTexel;
    }

    public static StorageFormat parse(String format) {
        return valueOf(format.toUpperCase(Locale.ROOT));
    }
}
