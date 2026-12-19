package net.methanium.veiled.spatial.navigation.page;

import java.util.List;
import java.util.Objects;
import net.minecraft.world.phys.Vec3;

public sealed interface ShardedNavigationPage {
    int NODES_PER_SHARD = 1_024;
    int ADJACENCY_PER_PAGE = 256;
    int SEED_CELL_SIZE = 2;
    int SEED_BUCKETS = 16;

    enum Kind {
        NODES(0), OUTGOING(1), INCOMING(2), SEEDS(3);

        private final int code;

        Kind(int code) { this.code = code; }
        public int code() { return code; }
        public boolean adjacency() { return this == OUTGOING || this == INCOMING; }

        public static Kind fromCode(int code) {
            return switch (code) {
                case 0 -> NODES;
                case 1 -> OUTGOING;
                case 2 -> INCOMING;
                case 3 -> SEEDS;
                default -> throw new IllegalArgumentException("Unknown physical page kind");
            };
        }
    }

    record Key(NavigationPageId coordinate, long shard, int localNode, Kind kind, long firstOrdinal)
            implements Comparable<Key> {
        public Key {
            Objects.requireNonNull(coordinate);
            Objects.requireNonNull(kind);
            if (shard < 0 || firstOrdinal < 0 || firstOrdinal % ADJACENCY_PER_PAGE != 0 || switch (kind) {
                case NODES -> localNode != -1 || firstOrdinal != 0;
                case SEEDS -> shard != Long.MAX_VALUE || localNode < 0 || localNode >= SEED_BUCKETS;
                case OUTGOING, INCOMING -> localNode < 0 || localNode >= NavigationPage.MAX_NODES;
            })
                throw new IllegalArgumentException("Invalid sharded physical page key");
        }

        public static Key nodes(NavigationPageId coordinate, long shard) {
            return new Key(coordinate, shard, -1, Kind.NODES, 0);
        }

        public static Key adjacency(NavigationNodeRef ref, Kind kind, long ordinal) {
            if (ordinal < 0) throw new IllegalArgumentException("Negative adjacency ordinal");
            return new Key(ref.page(), ref.shard(), ref.localId(), kind, ordinal - ordinal % ADJACENCY_PER_PAGE);
        }

        public static Key seeds(NavigationPageId coordinate, int bucket, long first) {
            return new Key(coordinate, Long.MAX_VALUE, bucket, Kind.SEEDS, first);
        }

        public void requirePhysical() {
            if (localNode >= NODES_PER_SHARD) throw new IllegalArgumentException("Physical page owner exceeds its shard");
        }

        @Override public int compareTo(Key other) {
            int order = coordinate.compareTo(other.coordinate);
            if (order == 0) order = Long.compare(shard, other.shard);
            if (order == 0) order = Integer.compare(localNode, other.localNode);
            if (order == 0) order = Integer.compare(kind.code(), other.kind.code());
            return order == 0 ? Long.compare(firstOrdinal, other.firstOrdinal) : order;
        }
    }

    record Node(NavigationNode geometry, long outgoing, long incoming) {
        public Node {
            Objects.requireNonNull(geometry);
            if (outgoing < 0 || incoming < 0) throw new IllegalArgumentException("Negative navigation adjacency count");
        }
    }

    record Nodes(Key key, List<Node> entries) implements ShardedNavigationPage {
        public Nodes {
            entries = List.copyOf(entries);
            validatePage(key, Kind.NODES, entries.size(), NODES_PER_SHARD);
            for (int index = 0; index < entries.size(); index++) {
                var geometry = entries.get(index).geometry();
                if (geometry.id() != index || !NavigationPage.validPoint(geometry.position())
                        || !NavigationPageId.containing(geometry.position()).equals(key.coordinate()))
                    throw new IllegalArgumentException("Physical node is outside its shard");
            }
        }

        @Override public int size() { return entries.size(); }
    }

    record Outgoing(Key key, List<NavigationPage.Arc> entries) implements ShardedNavigationPage {
        public Outgoing {
            entries = List.copyOf(entries);
            validatePage(key, Kind.OUTGOING, entries.size(), ADJACENCY_PER_PAGE);
            for (var arc : entries) requireShardedRef(arc.target());
        }

        @Override public int size() { return entries.size(); }
    }

    record Incoming(Key key, List<NavigationNodeRef> entries) implements ShardedNavigationPage {
        public Incoming {
            entries = List.copyOf(entries);
            validatePage(key, Kind.INCOMING, entries.size(), ADJACENCY_PER_PAGE);
            NavigationNodeRef previous = null;
            for (var ref : entries) {
                requireShardedRef(ref);
                if (previous != null && previous.compareTo(ref) >= 0)
                    throw new IllegalArgumentException("Physical predecessors are not strictly ordered");
                previous = ref;
            }
        }

        @Override public int size() { return entries.size(); }
    }

    record Seed(NavigationNodeRef ref, Vec3 position) {
        public Seed {
            requireShardedRef(ref);
            if (!NavigationPage.validPoint(position) || !NavigationPageId.containing(position).equals(ref.page()))
                throw new IllegalArgumentException("Physical seed is outside its coordinate");
        }
    }

    record Seeds(Key key, List<Seed> entries) implements ShardedNavigationPage {
        public Seeds {
            entries = List.copyOf(entries);
            validatePage(key, Kind.SEEDS, entries.size(), ADJACENCY_PER_PAGE);
            NavigationNodeRef previous = null;
            for (var seed : entries) {
                if (!seed.ref().page().equals(key.coordinate()) || seedCell(seed.position()) != key.localNode() / 2
                        || previous != null && previous.compareTo(seed.ref()) >= 0)
                    throw new IllegalArgumentException("Invalid physical seed order or cell");
                previous = seed.ref();
            }
        }

        @Override public int size() { return entries.size(); }
    }

    static int seedBucket(NavigationNode node) {
        return seedCell(node.position()) * 2 + (node.kind() == NavigationNodeKind.LADDER ? 1 : 0);
    }

    static int seedBucket(int cellX, int cellY, int cellZ, boolean climbing) {
        return ((cellX & 1) * 4 + (cellY & 1) * 2 + (cellZ & 1)) * 2 + (climbing ? 1 : 0);
    }

    private static int seedCell(Vec3 point) {
        return seedBucket((int) Math.floor(point.x / SEED_CELL_SIZE), (int) Math.floor(point.y / SEED_CELL_SIZE),
            (int) Math.floor(point.z / SEED_CELL_SIZE), false) / 2;
    }

    Key key();
    int size();

    private static void validatePage(Key key, Kind kind, int count, int capacity) {
        key.requirePhysical();
        if (key.kind() != kind || count <= 0 || count > capacity)
            throw new IllegalArgumentException("Invalid sharded physical page size or kind");
    }

    private static void requireShardedRef(NavigationNodeRef ref) {
        if (ref.localId() >= NODES_PER_SHARD) throw new IllegalArgumentException("Physical reference exceeds its shard");
    }
}
