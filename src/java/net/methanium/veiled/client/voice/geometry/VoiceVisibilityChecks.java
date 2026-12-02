package net.methanium.veiled.client.voice.geometry;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.client.performance.FairClientWorkQueue;
import net.methanium.veiled.client.performance.WorkSlice;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class VoiceVisibilityChecks {
    public enum Visibility { CLEAR, BLOCKED, PENDING }

    @FunctionalInterface
    public interface SegmentProbe {
        boolean clear(Vec3 from, Vec3 to);
    }

    private record Ray(Vec3 source, Vec3 listener, long observedNanos, long stamp) {
        boolean describes(Vec3 currentSource, Vec3 currentListener, long currentStamp) {
            return stamp == currentStamp && source.equals(currentSource) && listener.equals(currentListener);
        }
    }

    private record Sample(Ray ray, Visibility visibility) {}

    private static final class Check {
        final Ray ray;
        final int steps;
        int next;

        Check(Ray ray, int steps) {
            this.ray = ray;
            this.steps = steps;
        }
    }

    private final FairClientWorkQueue<UUID> queue = new FairClientWorkQueue<>();
    private final Map<UUID, Check> checks = new HashMap<>();
    private final Map<UUID, Sample> samples = new HashMap<>();

    public void observe(UUID speaker, Vec3 source, Vec3 listener, long observedNanos, long stamp) {
        var sample = samples.get(speaker);
        if (sample != null && sample.ray().describes(source, listener, stamp)) return;
        samples.remove(speaker);

        var check = checks.get(speaker);
        if (check != null && check.ray.stamp() == stamp) return;
        var ray = new Ray(source, listener, observedNanos, stamp);
        int steps = Math.max(1, (int) Math.ceil(source.distanceTo(listener) * 2));
        if (steps > 4096) {
            invalidate(speaker);
            samples.put(speaker, new Sample(ray, Visibility.BLOCKED));
            return;
        }
        checks.put(speaker, new Check(ray, steps));
        queue.offer(speaker);
    }

    public void advance(WorkSlice slice, SegmentProbe probe) {
        queue.advance(slice, speaker -> {
            var check = checks.get(speaker);
            Vec3 from = check.ray.source().lerp(check.ray.listener(), (double) check.next / check.steps);
            Vec3 to = check.ray.source().lerp(check.ray.listener(), (double) (check.next + 1) / check.steps);
            boolean clear = probe.clear(from, to);
            if (clear && ++check.next < check.steps) return false;

            checks.remove(speaker);
            samples.put(speaker, new Sample(check.ray, clear ? Visibility.CLEAR : Visibility.BLOCKED));
            return true;
        });
    }

    public Visibility current(UUID speaker, Vec3 source, Vec3 listener, long stamp) {
        var sample = samples.get(speaker);
        return sample != null && sample.ray().describes(source, listener, stamp)
            ? sample.visibility() : Visibility.PENDING;
    }

    public long observedNanos(UUID speaker) { return samples.get(speaker).ray().observedNanos(); }

    public boolean contains(UUID speaker, BlockPos position) {
        return overlapsBounds(speaker, position.getX(), position.getX(), position.getY(), position.getY(),
            position.getZ(), position.getZ());
    }

    public boolean overlapsChunk(UUID speaker, int x, int z) {
        return overlapsBounds(speaker, x << 4, (x << 4) + 15, Integer.MIN_VALUE, Integer.MAX_VALUE,
            z << 4, (z << 4) + 15);
    }

    private boolean overlapsBounds(UUID speaker, int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
        var ray = dependency(speaker);
        if (ray == null) return false;
        var from = BlockPos.containing(ray.source());
        var to = BlockPos.containing(ray.listener());
        return overlaps(from.getX(), to.getX(), minX, maxX)
            && overlaps(from.getY(), to.getY(), minY, maxY)
            && overlaps(from.getZ(), to.getZ(), minZ, maxZ);
    }

    private static boolean overlaps(int from, int to, int min, int max) {
        return Math.min(from, to) - 1 <= max && Math.max(from, to) + 1 >= min;
    }

    private Ray dependency(UUID speaker) {
        var check = checks.get(speaker);
        var sample = samples.get(speaker);
        return check != null ? check.ray : sample == null ? null : sample.ray();
    }

    public void invalidate(UUID speaker) {
        queue.remove(speaker);
        checks.remove(speaker);
        samples.remove(speaker);
    }

    public void retain(Set<UUID> active) {
        queue.retain(active);
        checks.keySet().retainAll(active);
        samples.keySet().retainAll(active);
    }

    public void clear() {
        queue.clear();
        checks.clear();
        samples.clear();
    }
}
