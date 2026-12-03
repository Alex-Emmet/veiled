package net.methanium.veiled.gradle.renderer;

import java.util.Objects;

public record ResourceUse(Target target, Access access, Frame frame, Side side) {
    public ResourceUse {
        Objects.requireNonNull(target);
        Objects.requireNonNull(access);
        Objects.requireNonNull(frame);
        Objects.requireNonNull(side);
    }

    public record Target(Object name, String format, String channels) {}

    public enum Access { SAMPLE, FRAMEBUFFER_WRITE, IMAGE_WRITE }

    public enum Frame { CURRENT, PREVIOUS }

    public enum Side { READABLE, FLIPPED, IMAGE }
}
