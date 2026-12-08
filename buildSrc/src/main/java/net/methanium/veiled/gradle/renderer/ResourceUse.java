package net.methanium.veiled.gradle.renderer;

import java.util.Map;
import java.util.Objects;

public record ResourceUse(Target target, Access access, Frame frame, Side side, String binding,
        CapabilityPredicate enabled, boolean bindingRequired) {
    public ResourceUse {
        Objects.requireNonNull(target);
        Objects.requireNonNull(access);
        Objects.requireNonNull(frame);
        Objects.requireNonNull(side);
        Objects.requireNonNull(binding);
    }

    public ResourceUse(Target target, Access access, Frame frame, Side side) {
        this(target, access, frame, side, defaultBinding(target, access), null, false);
    }

    public ResourceUse(Target target, Access access, Frame frame, Side side, String binding, CapabilityPredicate enabled) {
        this(target, access, frame, side, binding, enabled, false);
    }

    public ResourceUse requireBinding() {
        return new ResourceUse(target, access, frame, side, binding, enabled, true);
    }

    public boolean active(Map<String, Integer> macros) {
        return enabled == null || enabled.test(macros);
    }

    private static String defaultBinding(Target target, Access access) {
        return target.name() instanceof Integer number
            ? (access == Access.IMAGE_WRITE ? "colorimg" : "colortex") + number
            : target.name().toString();
    }

    public record Target(Object name, String format, String channels, int dimensions) {
        public Target(Object name, String format, String channels) {
            this(name, format, channels, 2);
        }
    }

    public enum Access { SAMPLE, DIMENSIONS, FRAMEBUFFER_WRITE, IMAGE_WRITE }

    public enum Frame { CURRENT, PREVIOUS }

    public enum Side { READABLE, FLIPPED, IMAGE }
}
