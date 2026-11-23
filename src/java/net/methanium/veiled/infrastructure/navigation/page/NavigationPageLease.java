package net.methanium.veiled.infrastructure.navigation.page;

import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;

public final class NavigationPageLease implements AutoCloseable {
    private static final class Owner {
        final NavigationPage page;
        final NavigationAccounting.Charge charge;
        final long units;
        int leases = 1;

        Owner(NavigationPage page, NavigationAccounting accounting) {
            this.page = page;
            long retained = page.nodes().size();
            for (var node : page.nodes()) {
                retained += node.incoming().size() + node.outgoing().size();
                for (var arc : node.outgoing()) retained += arc.passage().size() + arc.portals().size();
            }
            units = retained;
            charge = accounting.retain(NavigationAccounting.Kind.GRAPH_UNITS, units);
        }
    }

    private final Owner owner;
    private boolean closed;

    public NavigationPageLease(NavigationPage page, NavigationAccounting accounting) {
        this(new Owner(page, accounting));
    }

    private NavigationPageLease(Owner owner) { this.owner = owner; }

    public NavigationPage page() { return owner.page; }
    public long units() { return owner.units; }

    public NavigationPageLease retain() {
        synchronized (owner) {
            if (closed) throw new IllegalStateException("Navigation page lease is closed");
            owner.leases++;
            return new NavigationPageLease(owner);
        }
    }

    @Override public void close() {
        synchronized (owner) {
            if (!closed && --owner.leases == 0) owner.charge.close();
            closed = true;
        }
    }
}
