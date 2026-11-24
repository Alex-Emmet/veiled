package net.methanium.veiled.infrastructure.navigation.page;

import java.util.List;
import java.util.Objects;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;

public sealed interface ShardedNavigationPage {
    int NODES_PER_SHARD = 1_024;
    int ADJACENCY_PER_PAGE = 256;

    enum Kind {
        NODES(0), OUTGOING(1), INCOMING(2);

        private final int code;

        Kind(int code) { this.code = code; }
        public int code() { return code; }

        public static Kind fromCode(int code) {
            return switch (code) {
                case 0 -> NODES;
                case 1 -> OUTGOING;
                case 2 -> INCOMING;
                default -> throw new IllegalArgumentException("Unknown physical page kind");
            };
        }
    }

    record Key(NavigationPageId coordinate, long shard, int localNode, Kind kind, long firstOrdinal)
            implements Comparable<Key> {
        public Key {
            Objects.requireNonNull(coordinate);
            Objects.requireNonNull(kind);
            if (shard < 0 || (kind == Kind.NODES
                    ? localNode != -1 || firstOrdinal != 0
                    : localNode < 0 || localNode >= NavigationPage.MAX_NODES || firstOrdinal < 0 || firstOrdinal % ADJACENCY_PER_PAGE != 0))
                throw new IllegalArgumentException("Invalid sharded physical page key");
        }

        public static Key nodes(NavigationPageId coordinate, long shard) {
            return new Key(coordinate, shard, -1, Kind.NODES, 0);
        }

        public static Key adjacency(NavigationNodeRef ref, Kind kind, long ordinal) {
            if (ordinal < 0) throw new IllegalArgumentException("Negative adjacency ordinal");
            return new Key(ref.page(), ref.shard(), ref.localId(), kind, ordinal - ordinal % ADJACENCY_PER_PAGE);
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
