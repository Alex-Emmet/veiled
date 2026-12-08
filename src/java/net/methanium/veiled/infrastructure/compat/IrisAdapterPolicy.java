package net.methanium.veiled.infrastructure.compat;

import java.util.Optional;

public final class IrisAdapterPolicy {
    public static final String SUPPORTED_FRIENDLY_VERSION = "1.11.7+mc26.3";

    public enum Selection { ABSENT, PINNED, UNSUPPORTED }

    private static volatile Selection selection = Selection.ABSENT;

    private IrisAdapterPolicy() {}

    public static Selection select(Optional<String> friendlyVersion) {
        if (friendlyVersion.isEmpty()) return Selection.ABSENT;
        return SUPPORTED_FRIENDLY_VERSION.equals(friendlyVersion.orElseThrow())
            ? Selection.PINNED : Selection.UNSUPPORTED;
    }

    static Selection initialize(Optional<String> friendlyVersion) {
        selection = select(friendlyVersion);
        return selection;
    }

    public static boolean isPinned() {
        return selection == Selection.PINNED;
    }
}
