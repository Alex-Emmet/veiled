package net.methanium.veiled.client.atmosphere.temporal;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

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

    synchronized LightingInvalidationPlan freeze(Object activeWorld, Object activeConnection, boolean transportPending) {
        boolean replaced = activeWorld != world.get() || activeConnection != connection.get();
        if (replaced) {
            world = new WeakReference<>(activeWorld);
            connection = new WeakReference<>(activeConnection);
            worldEpoch++;
            pending.clear();
            overflow = false;
            previousTransportPending = false;
        }

        // The renderer cannot yet prove finite influence or settled transport.
        boolean reset = replaced || overflow || !pending.isEmpty() || transportPending || previousTransportPending;
        var plan = new LightingInvalidationPlan(reset, pending, List.of());
        previousTransportPending = transportPending;
        pending.clear();
        overflow = false;
        return plan;
    }

    public enum ChangeKind { EMISSION, OPTICAL_TOPOLOGY, SKY_TRANSPORT, UNKNOWN }

    public record LightingChange(long worldEpoch, long position, int previousEmission, int nextEmission, ChangeKind kind) {}

    public record ReactiveRegion(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {}

    public record LightingInvalidationPlan(boolean globalReset, List<LightingChange> changes, List<ReactiveRegion> regions) {
        public LightingInvalidationPlan {
            changes = List.copyOf(changes);
            regions = List.copyOf(regions);
        }
    }
}
