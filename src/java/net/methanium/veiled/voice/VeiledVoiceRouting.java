package net.methanium.veiled.voice;

import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.acoustic.AcousticVoiceSnapshot;

public final class VeiledVoiceRouting {
    private static final AtomicReference<AcousticVoiceSnapshot> SNAPSHOT = new AtomicReference<>(AcousticVoiceSnapshot.empty());
    private VeiledVoiceRouting() {}
    public static void publish(AcousticVoiceSnapshot snapshot) { SNAPSHOT.set(snapshot); }
    public static AcousticVoiceSnapshot snapshot() { return SNAPSHOT.get(); }
    public static void clear() { SNAPSHOT.set(AcousticVoiceSnapshot.empty()); }
}
