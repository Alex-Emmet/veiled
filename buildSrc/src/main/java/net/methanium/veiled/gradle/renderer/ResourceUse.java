package net.methanium.veiled.gradle.renderer;

import java.util.Objects;

public record ResourceUse(Target target, Access access, Frame frame, Side side,
        boolean disjointPerInvocation) {
    public ResourceUse(Target target, Access access, Frame frame, Side side) {
        this(target, access, frame, side, false);
    }

    public ResourceUse {
        Objects.requireNonNull(target);
        Objects.requireNonNull(access);
        Objects.requireNonNull(frame);
        Objects.requireNonNull(side);
        if (access == Access.IMAGE_READ_WRITE && (side != Side.IMAGE || !disjointPerInvocation)) {
            throw new IllegalArgumentException("Read/write image access requires disjoint invocations");
        }
    }

    public record Target(Object name, String format, String channels) {}

    public enum Access { SAMPLE, FRAMEBUFFER_WRITE, IMAGE_WRITE, IMAGE_READ_WRITE }

    public enum Frame { CURRENT, PREVIOUS }

    public enum Side { READABLE, FLIPPED, IMAGE }
}
