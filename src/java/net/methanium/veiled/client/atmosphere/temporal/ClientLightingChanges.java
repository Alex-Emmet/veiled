package net.methanium.veiled.client.atmosphere.temporal;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;

public final class ClientLightingChanges {
    private final int capacity;
    private final List<LightingChange> pending = new ArrayList<>();
    private WeakReference<Object> world = new WeakReference<>(null);
    private WeakReference<Object> connection = new WeakReference<>(null);
    private long worldEpoch;
    private boolean overflow;
    private boolean previousTransportPending;

    ClientLightingChanges(int capacity) {
        this.capacity = capacity;
    }

    synchronized void record(Object sourceWorld, long position, int previousEmission, int nextEmission, ChangeKind kind) {
        if (sourceWorld == null || sourceWorld != world.get() || overflow) return;

        if (pending.size() == capacity) {
            pending.clear();
            overflow = true;
            return;
        }
        pending.add(new LightingChange(worldEpoch, position, previousEmission, nextEmission, kind));
    }

    synchronized LightingInvalidationPlan freeze(Object activeWorld, Object activeConnection, boolean transportPending,
            boolean localEmissionSupported) {
        boolean replaced = activeWorld != world.get() || activeConnection != connection.get();
        if (replaced) {
            world = new WeakReference<>(activeWorld);
            connection = new WeakReference<>(activeConnection);
            worldEpoch++;
            pending.clear();
            overflow = false;
            previousTransportPending = false;
        }

        boolean reset = replaced || overflow || transportPending || previousTransportPending
            || (!pending.isEmpty() && (!localEmissionSupported
                || pending.stream().anyMatch(change -> change.kind() != ChangeKind.EMISSION)));
        var region = reset ? null : emissionBounds();
        var plan = new LightingInvalidationPlan(reset, pending, region);
        previousTransportPending = transportPending;
        pending.clear();
        overflow = false;
        return plan;
    }

    private ReactiveRegion emissionBounds() {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (var change : pending) {
            var pos = BlockPos.of(change.position());
            // Vanilla block light attenuates by at least one per block; allow adjacent samples and interpolation.
            int radius = Math.max(change.previousEmission(), change.nextEmission()) + 2;
            minX = Math.min(minX, pos.getX() - radius);
            minY = Math.min(minY, pos.getY() - radius);
            minZ = Math.min(minZ, pos.getZ() - radius);
            maxX = Math.max(maxX, pos.getX() + 1 + radius);
            maxY = Math.max(maxY, pos.getY() + 1 + radius);
            maxZ = Math.max(maxZ, pos.getZ() + 1 + radius);
        }
        return pending.isEmpty() ? null : new ReactiveRegion(minX, minY, minZ, maxX, maxY, maxZ);
    }

    public enum ChangeKind { EMISSION, OPTICAL_TOPOLOGY, SKY_TRANSPORT, UNKNOWN }

    public record LightingChange(long worldEpoch, long position, int previousEmission, int nextEmission, ChangeKind kind) {}

    public record ReactiveRegion(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {}

    public record LightingInvalidationPlan(boolean globalReset, List<LightingChange> changes, ReactiveRegion region) {
        public LightingInvalidationPlan {
            changes = List.copyOf(changes);
        }
    }
}
