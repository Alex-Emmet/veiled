package net.methanium.veiled.network.view;

public record NightResponseView(boolean required, long requiredRevision, boolean confirmed) {
    public static final NightResponseView NONE = new NightResponseView(false, 0, true);
}
