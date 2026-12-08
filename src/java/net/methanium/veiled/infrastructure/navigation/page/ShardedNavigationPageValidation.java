package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.map.model.position.PositionRegion;

final class ShardedNavigationPageValidation {
    private final long expectedCount;
    private final PositionRegion originTarget;
    private ShardedNavigationPage.Key previous;
    private ShardedNavigationPage.Nodes shard;
    private NavigationNodeRef priorIncoming;
    private int local;
    private long count, payloadEnd, outgoing, incoming;
    private long totalOutgoing, totalIncoming;
    private NavigationNodeRef origin;

    ShardedNavigationPageValidation(long expectedCount, PositionRegion originTarget) {
        this.expectedCount = expectedCount;
        this.originTarget = originTarget;
    }

    void accept(ShardedNavigationPage page, long offset, int length) throws IOException {
        var key = page.key();
        if (++count > expectedCount || offset < payloadEnd || previous != null && previous.compareTo(key) >= 0)
            throw ShardedNavigationFile.invalid("Physical directory entries overlap or are out of order");
        payloadEnd = offset + length;
        previous = key;

        if (page instanceof ShardedNavigationPage.Nodes nodes) {
            beginShard(nodes);
            return;
        }
        if (shard == null || !key.coordinate().equals(shard.key().coordinate()) || key.shard() != shard.key().shard()
                || key.localNode() >= shard.size())
            throw ShardedNavigationFile.invalid("Physical adjacency has no containing node shard");
        while (local < key.localNode()) advanceNode();
        var node = shard.entries().get(local);
        switch (page) {
            case ShardedNavigationPage.Outgoing arcs -> {
                checkContinuation(key, arcs.size(), outgoing, node.outgoing());
                outgoing += arcs.size();
                totalOutgoing += arcs.size();
            }
            case ShardedNavigationPage.Incoming refs -> {
                checkContinuation(key, refs.size(), incoming, node.incoming());
                if (priorIncoming != null && priorIncoming.compareTo(refs.entries().getFirst()) >= 0)
                    throw ShardedNavigationFile.invalid("Physical incoming adjacency is not strictly ordered");
                priorIncoming = refs.entries().getLast();
                incoming += refs.size();
                totalIncoming += refs.size();
            }
            case ShardedNavigationPage.Nodes ignored -> throw new IllegalStateException();
        }
    }

    private void beginShard(ShardedNavigationPage.Nodes nodes) throws IOException {
        finishShard();
        var key = nodes.key();
        long expectedShard = shard != null && shard.key().coordinate().equals(key.coordinate())
            ? shard.key().shard() + 1 : 0;
        if (key.shard() != expectedShard) throw ShardedNavigationFile.invalid("Physical shard sequence is discontinuous");
        shard = nodes;
        local = 0;
        if (origin == null && originTarget != null) {
            for (var entry : nodes.entries()) {
                var point = entry.geometry().position();
                if (originTarget.target().contains(point.x, point.y, point.z)) {
                    origin = new NavigationNodeRef(key.coordinate(), key.shard(), entry.geometry().id());
                    break;
                }
            }
        }
    }

    private static void checkContinuation(ShardedNavigationPage.Key key, int size, long previous, long count) throws IOException {
        if (key.firstOrdinal() != previous || previous >= count || size != ShardedNavigationFile.continuationSize(count, previous))
            throw ShardedNavigationFile.invalid("Physical adjacency continuation is missing or incomplete");
    }

    private void advanceNode() throws IOException {
        var node = shard.entries().get(local);
        if (outgoing != node.outgoing() || incoming != node.incoming())
            throw ShardedNavigationFile.invalid("Physical node degree differs from its adjacency pages");
        local++;
        outgoing = incoming = 0;
        priorIncoming = null;
    }

    private void finishShard() throws IOException {
        if (shard != null) {
            while (local < shard.size()) advanceNode();
        }
    }

    void finish() throws IOException {
        finishShard();
        if (count != expectedCount) throw ShardedNavigationFile.invalid("Physical directory count does not match");
        if (totalOutgoing != totalIncoming) throw ShardedNavigationFile.invalid("Physical adjacency totals differ");
    }

    NavigationNodeRef origin() { return origin; }
}
