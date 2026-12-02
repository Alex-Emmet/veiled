package net.methanium.veiled.infrastructure.voice;

import java.util.concurrent.atomic.AtomicReference;

public final class VoiceModerationBridge {
    private static final AtomicReference<VoiceModerationSnapshot> SNAPSHOT =
        new AtomicReference<>(VoiceModerationSnapshot.empty());

    private VoiceModerationBridge() {}

    public static void publish(VoiceModerationSnapshot snapshot) {
        SNAPSHOT.set(snapshot);
    }

    public static VoiceModerationSnapshot snapshot() {
        return SNAPSHOT.get();
    }

    public static void clear() {
        SNAPSHOT.set(VoiceModerationSnapshot.empty());
    }
}
