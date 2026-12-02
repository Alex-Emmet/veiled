package net.methanium.veiled.client.voice.geometry;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

public final class VoicePathCache {
    public record Entry(long worldGeneration, long geometryRevision, Vec3 speaker, Vec3 listener,
                        VoiceGeometrySnapshot scene, VoicePathSolver.Result result, long geometryCapturedNanos, long endpointsObservedNanos) {
        public boolean matches(long generation, Vec3 source, Vec3 target, double threshold) {
            return worldGeneration == generation && speaker.distanceToSqr(source) < threshold * threshold
                && listener.distanceToSqr(target) < threshold * threshold;
        }
    }
    private final Map<UUID, Entry> entries = new HashMap<>();
    public Entry get(UUID speaker) { return entries.get(speaker); }
    public void put(UUID speaker, Entry entry) { entries.put(speaker, entry); }
    public void remove(UUID speaker) { entries.remove(speaker); }
    public void retain(Set<UUID> speakers) { entries.keySet().retainAll(speakers); }
    public void clear() { entries.clear(); }
}
