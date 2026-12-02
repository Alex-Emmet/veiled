package net.methanium.veiled.infrastructure.acoustic.search;

public final class AcousticPagesPending extends RuntimeException {
    AcousticPagesPending() {
        super("Acoustic geometry pages are pending", null, false, false);
    }
}
