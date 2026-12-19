package net.methanium.veiled.infrastructure.navigation.page;

import java.util.List;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;

public final class NavigationPageLease implements AutoCloseable {
    private static final class Owner {
        final NavigationPage page;
        final ShardedNavigationPage physical;
        final NavigationAccounting.Charge charge;
        final long units;
        int leases = 1;

        Owner(NavigationPage page, NavigationAccounting accounting) {
            this.page = page;
            physical = null;
            long retained = page.nodes().size();
            for (var node : page.nodes()) {
                retained += node.incoming().size() + node.outgoing().size();
                for (var arc : node.outgoing()) retained += arc.passage().size() + arc.portals().size();
            }
            units = retained;
            charge = accounting.retain(NavigationAccounting.Kind.GRAPH_UNITS, units);
        }

        Owner(ShardedNavigationPage physical, NavigationAccounting accounting) {
            page = null;
            this.physical = physical;
            long retained = physical.size();
            if (physical instanceof ShardedNavigationPage.Outgoing outgoing) {
                for (var arc : outgoing.entries()) retained += arc.passage().size() + arc.portals().size();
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

    public NavigationPageLease(ShardedNavigationPage page, NavigationAccounting accounting) {
        this(new Owner(page, accounting));
    }

    private NavigationPageLease(Owner owner) { this.owner = owner; }

    public NavigationPage page() { return owner.page; }
    public int nodeCount() {
        return owner.physical instanceof ShardedNavigationPage.Nodes nodes ? nodes.size() : page().nodes().size();
    }

    public boolean mayHaveMoreNodes() {
        return owner.physical instanceof ShardedNavigationPage.Nodes nodes && nodes.size() == ShardedNavigationPage.NODES_PER_SHARD;
    }

    public List<ShardedNavigationPage.Seed> seeds() { return ((ShardedNavigationPage.Seeds) owner.physical).entries(); }

    public ShardedNavigationPage.Node node(int local) {
        if (owner.physical instanceof ShardedNavigationPage.Nodes nodes) return nodes.entries().get(local);
        var node = page().nodes().get(local);
        return new ShardedNavigationPage.Node(node.geometry(), node.outgoing().size(), node.incoming().size());
    }

    public List<NavigationPage.Arc> outgoing(NavigationNodeRef ref, long first) {
        return owner.physical instanceof ShardedNavigationPage.Outgoing outgoing ? outgoing.entries()
            : slice(page().nodes().get(ref.localId()).outgoing(), first);
    }

    public List<NavigationNodeRef> incoming(NavigationNodeRef ref, long first) {
        return owner.physical instanceof ShardedNavigationPage.Incoming incoming ? incoming.entries()
            : slice(page().nodes().get(ref.localId()).incoming(), first);
    }

    private static <T> List<T> slice(List<T> entries, long first) {
        return entries.subList(Math.toIntExact(first),
            Math.toIntExact(Math.min(entries.size(), first + ShardedNavigationPage.ADJACENCY_PER_PAGE)));
    }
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
