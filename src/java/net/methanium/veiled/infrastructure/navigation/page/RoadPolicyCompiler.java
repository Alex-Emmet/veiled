package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex;
import net.methanium.veiled.map.navigation.DestinationKey;
import org.h2.mvstore.MVMap;

final class RoadPolicyCompiler {
    private static final int FANOUT = RoadIndex.POLICY_RECORDS_PER_PAGE;
    private static final int QUANTUM = 256;

    private record Label(RoadIndex.DestinationHint hint, long terminal) {}

    @FunctionalInterface
    interface Output {
        void page(long ordinal, RoadIndex.Policy page) throws IOException;
    }

    private final NavigationScratchIndex scratch;
    private final MVMap<String, byte[]> incoming, approaches, labels, frontier;
    private final Runnable checkpoint;

    RoadPolicyCompiler(NavigationScratchIndex scratch, Runnable checkpoint) {
        this.scratch = scratch;
        this.checkpoint = checkpoint;
        incoming = scratch.map("road-policy-incoming");
        approaches = scratch.map("road-policy-approaches");
        labels = scratch.map("road-policy-labels");
        frontier = scratch.map("road-policy-frontier");
    }

    void road(RoadIndex.Descriptor route, long page) {
        var key = NavigationScratchIndex.key(route.toId()) + NavigationScratchIndex.number(route.id());
        var row = ByteBuffer.allocate(5 * Long.BYTES);
        writeId(row, route.fromId());
        row.putDouble(route.cost()).putLong(route.id()).putLong(page);
        incoming.put(key, row.array());
        scratch.changed();
    }

    void approach(RoadIndex.Descriptor route) {
        var hint = new RoadIndex.DestinationHint(route.fromId(), route.cost(), route.id(), true, null, -1);
        approaches.put(route.destination().digest() + NavigationScratchIndex.key(route.fromId()), encode(new Label(hint, route.id())));
        scratch.changed();
    }

    long compile(DestinationKey destination, Output output) throws IOException {
        scratch.clear(labels);
        var search = new Search(destination);
        while (!search.advance(QUANTUM)) {}

        var pages = new Pages(output);
        var hints = new ArrayList<RoadIndex.DestinationHint>(FANOUT);
        var keys = labels.keyIterator(null);
        while (keys.hasNext()) {
            checkpoint.run();
            hints.add(decode(labels.get(keys.next())).hint());
            if (hints.size() == FANOUT) {
                pages.leaf(hints);
                hints.clear();
            }
        }
        if (!hints.isEmpty()) pages.leaf(hints);
        return pages.finish();
    }

    private final class Search {
        private final String destination;
        private Iterator<String> seeds;
        private Iterator<String> edges;
        private Label current;
        private String edgePrefix;

        Search(DestinationKey destination) {
            this.destination = destination.digest();
            seeds = approaches.keyIterator(this.destination);
        }

        boolean advance(int budget) {
            for (int step = 0; step < budget; step++) {
                checkpoint.run();
                if (seeds != null) {
                    if (seeds.hasNext()) {
                        String key = seeds.next();
                        if (key.startsWith(destination)) {
                            offer(decode(approaches.get(key)));
                            continue;
                        }
                    }
                    seeds = null;
                }
                if (edges != null && edges.hasNext()) {
                    var key = edges.next();
                    if (key.startsWith(edgePrefix)) {
                        var row = ByteBuffer.wrap(incoming.get(key));
                        var from = readId(row);
                        var hint = new RoadIndex.DestinationHint(from, current.hint().cost() + row.getDouble(), row.getLong(),
                            approaches.containsKey(destination + NavigationScratchIndex.key(from)), current.hint().point(), row.getLong());
                        offer(new Label(hint, current.terminal()));
                        continue;
                    }
                }
                String first = frontier.firstKey();
                if (first == null) return true;
                current = decode(frontier.remove(first));
                scratch.changed();
                edgePrefix = NavigationScratchIndex.key(current.hint().point());
                edges = incoming.keyIterator(edgePrefix);
            }
            return false;
        }
    }

    private void offer(Label candidate) {
        String key = NavigationScratchIndex.key(candidate.hint().point());
        byte[] old = labels.get(key);
        if (old != null) {
            var previous = decode(old);
            if (compare(candidate, previous) >= 0) return;
            frontier.remove(frontierKey(key, previous));
        }
        var row = encode(candidate);
        labels.put(key, row);
        frontier.put(frontierKey(key, candidate), row);
        scratch.changed();
    }

    private static int compare(Label first, Label second) {
        int cost = Double.compare(first.hint().cost(), second.hint().cost());
        if (cost != 0) return cost;
        int terminal = Long.compare(first.terminal(), second.terminal());
        return terminal != 0 ? terminal : Long.compare(first.hint().nextPassage(), second.hint().nextPassage());
    }

    private static String frontierKey(String point, Label label) {
        return NavigationScratchIndex.orderedDouble(label.hint().cost()) + NavigationScratchIndex.number(label.terminal()) + point;
    }

    private static final class Pages {
        private final Output output;
        private final ArrayList<List<RoadIndex.PolicyRange>> levels = new ArrayList<>();
        private long ordinal;

        Pages(Output output) { this.output = output; }

        void leaf(List<RoadIndex.DestinationHint> hints) throws IOException {
            long page = write(new RoadIndex.Policy(0, hints));
            add(0, new RoadIndex.PolicyRange(hints.getFirst().point(), page));
        }

        private void add(int level, RoadIndex.PolicyRange range) throws IOException {
            if (level == levels.size()) levels.add(new ArrayList<>());
            var ranges = levels.get(level);
            ranges.add(range);
            if (ranges.size() == FANOUT) branch(level, ranges);
        }

        private void branch(int level, List<RoadIndex.PolicyRange> ranges) throws IOException {
            long page = write(new RoadIndex.Policy(0, List.of(), ranges));
            var range = new RoadIndex.PolicyRange(ranges.getFirst().firstPoint(), page);
            ranges.clear();
            add(level + 1, range);
        }

        private long write(RoadIndex.Policy page) throws IOException {
            long number = ordinal;
            output.page(number, page);
            ordinal = Math.incrementExact(ordinal);
            return number;
        }

        // Pages are written child first, so the final ordinal is the authenticated root.
        long finish() throws IOException {
            for (int level = 0; level < levels.size(); level++) {
                var ranges = levels.get(level);
                if (!ranges.isEmpty() && (ranges.size() > 1 || level < levels.size() - 1)) branch(level, ranges);
            }
            return ordinal;
        }
    }

    private static byte[] encode(Label label) {
        var hint = label.hint();
        var row = ByteBuffer.allocate(8 * Long.BYTES + 1).putLong(label.terminal());
        writeId(row, hint.point());
        row.putDouble(hint.cost()).putLong(hint.nextPassage()).put((byte) (hint.hasApproach() ? 1 : 0));
        row.putLong(hint.nextRoadPage());
        if (hint.nextPoint() != null) writeId(row, hint.nextPoint());
        return row.array();
    }

    private static Label decode(byte[] bytes) {
        var row = ByteBuffer.wrap(bytes);
        long terminal = row.getLong();
        var point = readId(row);
        double cost = row.getDouble();
        long passage = row.getLong();
        boolean approach = row.get() != 0;
        long page = row.getLong();
        return new Label(new RoadIndex.DestinationHint(point, cost, passage, approach, page < 0 ? null : readId(row), page), terminal);
    }

    private static void writeId(ByteBuffer row, UUID id) {
        row.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
    }

    private static UUID readId(ByteBuffer row) {
        return new UUID(row.getLong(), row.getLong());
    }
}
