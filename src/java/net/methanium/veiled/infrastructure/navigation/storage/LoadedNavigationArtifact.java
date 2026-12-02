package net.methanium.veiled.infrastructure.navigation.storage;

import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.graph.PreparedNavigationGraph;

public final class LoadedNavigationArtifact implements AutoCloseable {
    private final Owner owner;
    private boolean closed;

    private static final class Owner {
        NavigationGraph graph;
        PreparedNavigationGraph prepared;
        final NavigationShape shape;
        final NavigationBytes encoded;
        final String hash;
        final NavigationAccounting accounting;
        final NavigationAccounting.Charge reservation;
        int leases = 1;

        Owner(NavigationGraph graph, PreparedNavigationGraph prepared, NavigationShape shape,
                NavigationBytes encoded, NavigationAccounting accounting, NavigationAccounting.Charge reservation) {
            this.graph = graph;
            this.prepared = prepared;
            this.shape = shape;
            hash = encoded.hash();
            this.accounting = accounting;
            this.reservation = reservation;
            this.encoded = encoded.move();
        }
    }

    LoadedNavigationArtifact(NavigationGraph graph, PreparedNavigationGraph prepared, NavigationShape shape,
            NavigationBytes encoded, NavigationAccounting accounting, NavigationAccounting.Charge reservation) {
        owner = new Owner(graph, prepared, shape, encoded, accounting, reservation);
    }

    private LoadedNavigationArtifact(Owner owner) {
        this.owner = owner;
    }

    public NavigationGraph graph() { return owner.graph; }
    public PreparedNavigationGraph prepared() { return owner.prepared; }
    public NavigationShape shape() { return owner.shape; }
    public int length() { return owner.encoded.length(); }
    public String hash() { return owner.hash; }
    public byte[] copy(int offset, int length) { return owner.encoded.copy(offset, length); }
    public void write(java.nio.file.Path path) throws java.io.IOException { owner.encoded.write(path); }
    public void write(java.nio.file.Path path, Runnable checkpoint) throws java.io.IOException {
        owner.encoded.write(path, checkpoint);
    }

    public void validateDestinations(java.util.List<net.methanium.veiled.map.model.position.PositionRegion> destinations) {
        validateDestinations(destinations, () -> {});
    }

    public void validateDestinations(java.util.List<net.methanium.veiled.map.model.position.PositionRegion> destinations,
            Runnable checkpoint) {
        checkpoint.run();
        if (destinations.isEmpty()) return;
        try (var scratch = retainScratch(shape().destinationUnits())) {
            net.methanium.veiled.infrastructure.navigation.graph.NavigationGraphValidator.validateDestinations(graph(), destinations, checkpoint);
        }
    }

    public long retainedUnits() {
        return owner.shape.graphUnits() + (owner.prepared == null ? 0 : owner.prepared.indexShape().units());
    }

    public LoadedNavigationArtifact retain() {
        synchronized (owner) {
            if (closed) throw new IllegalStateException("Navigation lease closed");
            var lease = new LoadedNavigationArtifact(owner);
            owner.leases++;
            return lease;
        }
    }

    public NavigationAccounting.Charge retainScratch(long units) {
        return owner.accounting.retain(NavigationAccounting.Kind.TEMPORARY_UNITS, units);
    }

    @Override
    public void close() {
        synchronized (owner) {
            if (closed) return;
            closed = true;
            if (--owner.leases == 0) {
                owner.graph = null;
                owner.prepared = null;
                owner.reservation.close();
                owner.encoded.close();
            }
        }
    }
}
