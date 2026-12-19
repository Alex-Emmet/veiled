package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.world.phys.Vec3;

final class ShardedNavigationPageValidation {
    private final long expectedCount;
    private final PositionRegion originTarget;
    private final SeedCoverage seeds;
    private ShardedNavigationPage.Key previous;
    private ShardedNavigationPage.Nodes shard;
    private NavigationNodeRef priorIncoming;
    private int local;
    private long count, payloadEnd, outgoing, incoming;
    private long totalOutgoing, totalIncoming;
    private NavigationNodeRef origin;

    ShardedNavigationPageValidation(long expectedCount, PositionRegion originTarget, boolean seedIndex) {
        this.expectedCount = expectedCount;
        this.originTarget = originTarget;
        seeds = seedIndex ? new SeedCoverage() : null;
    }

    void accept(ShardedNavigationPage page, long offset, int length) throws IOException {
        var key = page.key();
        if (++count > expectedCount || offset < payloadEnd || previous != null && previous.compareTo(key) >= 0)
            throw ShardedNavigationFile.invalid("Physical directory entries overlap or are out of order");
        if (seeds != null && previous != null && !previous.coordinate().equals(key.coordinate())) seeds.finish();
        payloadEnd = offset + length;
        previous = key;

        if (page instanceof ShardedNavigationPage.Nodes nodes) {
            beginShard(nodes);
            if (seeds != null) seeds.expect(nodes);
            return;
        }
        if (page instanceof ShardedNavigationPage.Seeds indexed) {
            if (seeds == null) throw ShardedNavigationFile.invalid("Physical seed index is outside its supported format");
            seeds.accept(indexed);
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
            case ShardedNavigationPage.Seeds ignored -> throw new IllegalStateException();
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
        if (seeds != null) seeds.finish();
        if (count != expectedCount) throw ShardedNavigationFile.invalid("Physical directory count does not match");
        if (totalOutgoing != totalIncoming) throw ShardedNavigationFile.invalid("Physical adjacency totals differ");
    }

    NavigationNodeRef origin() { return origin; }

    private static final class SeedCoverage {
        private final MessageDigest[] expected = new MessageDigest[ShardedNavigationPage.SEED_BUCKETS];
        private final MessageDigest[] indexed = new MessageDigest[ShardedNavigationPage.SEED_BUCKETS];
        private final long[] expectedCounts = new long[ShardedNavigationPage.SEED_BUCKETS];
        private final long[] indexedCounts = new long[ShardedNavigationPage.SEED_BUCKETS];
        private final ByteBuffer row = ByteBuffer.allocate(Long.BYTES + Integer.BYTES + 3 * Double.BYTES);

        void expect(ShardedNavigationPage.Nodes nodes) {
            for (var entry : nodes.entries()) {
                var geometry = entry.geometry();
                int bucket = ShardedNavigationPage.seedBucket(geometry);
                expectedCounts[bucket]++;
                add(expected, bucket, nodes.key().shard(), geometry.id(), geometry.position());
            }
        }

        void accept(ShardedNavigationPage.Seeds page) throws IOException {
            int bucket = page.key().localNode();
            long first = indexedCounts[bucket];
            long count = expectedCounts[bucket];
            if (page.key().firstOrdinal() != first || first >= count || page.size() != ShardedNavigationFile.continuationSize(count, first))
                throw ShardedNavigationFile.invalid("Physical seed continuation is missing or incomplete");
            for (var seed : page.entries()) add(indexed, bucket, seed.ref().shard(), seed.ref().localId(), seed.position());
            indexedCounts[bucket] += page.size();
        }

        void finish() throws IOException {
            for (int bucket = 0; bucket < expectedCounts.length; bucket++) {
                if (expectedCounts[bucket] != indexedCounts[bucket] || expectedCounts[bucket] > 0
                        && !MessageDigest.isEqual(expected[bucket].digest(), indexed[bucket].digest()))
                    throw ShardedNavigationFile.invalid("Physical seed coverage differs from its node shards");
                expectedCounts[bucket] = indexedCounts[bucket] = 0;
            }
        }

        private void add(MessageDigest[] digests, int bucket, long shard, int local, Vec3 point) {
            var digest = digests[bucket];
            if (digest == null) {
                try { digests[bucket] = digest = MessageDigest.getInstance("SHA-256"); }
                catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
            }
            row.clear();
            row.putLong(shard).putInt(local).putDouble(point.x).putDouble(point.y).putDouble(point.z);
            digest.update(row.array());
        }
    }
}
