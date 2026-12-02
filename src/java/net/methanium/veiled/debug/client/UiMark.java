package net.methanium.veiled.debug.client;

import java.util.Objects;

public record UiMark(long atNanos, NavigationReason reason, DiagnosticWorkload from,
        DiagnosticWorkload to, boolean required, boolean permittedChild, boolean editSetup) {
    public UiMark {
        Objects.requireNonNull(reason);
        Objects.requireNonNull(from);
        Objects.requireNonNull(to);
    }
}
