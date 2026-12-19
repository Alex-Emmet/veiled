package net.methanium.veiled.infrastructure.navigation.path;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.PriorityQueue;
import java.util.UUID;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex;
import net.minecraft.world.phys.Vec3;
import org.h2.mvstore.MVMap;

final class RoadSearchStore implements AutoCloseable {
    enum Admission { ACCEPTED, UNCHANGED }
    record RoadLabel(AttachmentScore score, LocalConnectorSearch.Attachment entry, UUID previous, PathPassage connection,
            long generation, double lowerBound, boolean preferred) {}
    record RoadVisit(UUID point, RoadLabel label, long generation) {}
    private record Queued(UUID point, double lowerBound, double connectorCost, UUID pointId, boolean preferred, long generation) {}

    // Estimated heap bytes for a resident label with its score, entry and connection, and for a queued visit.
    static final long LABEL_BYTES = 320, VISIT_BYTES = 96;
    static final long MAX_RESIDENT_BYTES = 4L << 20;

    // Matches the scratch key order so spilling does not change which visit is expanded next.
    private static final Comparator<UUID> IDS = Comparator.comparing(UUID::getMostSignificantBits, Long::compare)
        .thenComparing(UUID::getLeastSignificantBits, Long::compare);
    private static final Comparator<Queued> ORDER = Comparator.comparingDouble(Queued::lowerBound)
        .thenComparingDouble(Queued::connectorCost).thenComparing(Queued::pointId, IDS)
        .thenComparing(visit -> !visit.preferred()).thenComparing(Queued::point, IDS)
        .thenComparing(Queued::generation, Long::compareUnsigned);

    private HashMap<UUID, RoadLabel> residentLabels = new HashMap<>();
    private PriorityQueue<Queued> residentFrontier = new PriorityQueue<>(ORDER);
    private final long allowance;

    private NavigationScratchIndex scratch;
    private MVMap<String, byte[]> labels, frontier;
    private NavigationScratchIndex.StagedWrite spill;
    private boolean failed, closed;
    private final int cacheMegabytes;


    RoadSearchStore() { this(40_000, 80_000); }

    RoadSearchStore(int labels, int frontier) {
        this(labels, frontier, Math.min(MAX_RESIDENT_BYTES, labels * LABEL_BYTES + frontier * VISIT_BYTES));
    }

    RoadSearchStore(int labels, int frontier, long allowance) {
        if (labels < 1 || frontier < 1 || allowance < 0) throw new IllegalArgumentException("Invalid road resident allowance");
        cacheMegabytes = (int) Math.max(1, Math.min(8, ((long) Math.min(labels, frontier) * 512 + 1_048_575) / 1_048_576));
        this.allowance = allowance;
    }

    private long residentBytes() {
        return residentLabels == null ? 0 : residentLabels.size() * LABEL_BYTES + residentFrontier.size() * VISIT_BYTES;
    }

    boolean advanceMaintenance(PathWork work) throws IOException {
        available();
        if (spill == null) return true;
        try {
            scratch = spill.advance(work::take);
            if (scratch == null) return false;
            spill = null;
            labels = scratch.map("road-labels");
            frontier = scratch.map("road-visits");
            releaseResident();
            return true;
        } catch (IOException | RuntimeException failure) { throw fail(failure); }
    }

    boolean spilled() { return scratch != null; }
    boolean maintenancePending() { return spill != null; }

    UUID nextResidentPoint() {
        if (residentFrontier == null) return null;
        var next = residentFrontier.peek();
        return next != null && residentLabels.get(next.point()).generation() == next.generation() ? next.point() : null;
    }

    RoadLabel label(UUID point) throws IOException {
        available();
        if (!spilled()) return residentLabels.get(point);
        try {
            var bytes = labels.get(NavigationScratchIndex.key(point));
            return bytes == null ? null : decode(bytes);
        } catch (IOException failure) {
            failed = true;
            throw failure;
        } catch (RuntimeException failure) {
            throw fail(failure);
        }
    }

    Admission improve(UUID point, RoadLabel next) throws IOException {
        writable();
        var previous = label(point);
        if (previous != null && next.score().compareTo(previous.score()) >= 0) return Admission.UNCHANGED;
        long generation = previous == null ? 1 : Math.incrementExact(previous.generation());
        var installed = new RoadLabel(next.score(), next.entry(), next.previous(), next.connection(), generation,
            next.lowerBound(), next.preferred());
        var visit = new Queued(point, installed.lowerBound(), installed.score().connectorCost(), installed.score().pointId(),
            installed.preferred(), generation);
        if (scratch == null) {
            residentLabels.put(point, installed);
            residentFrontier.add(visit);
            if (residentBytes() > allowance) beginSpill();
            return Admission.ACCEPTED;
        }

        var bytes = encode(installed);
        try {
            frontier.put(priority(visit), encodeVisit(point, generation));
            labels.put(NavigationScratchIndex.key(point), bytes);
            scratch.changed();
            return Admission.ACCEPTED;
        } catch (RuntimeException failure) {
            throw fail(failure);
        }
    }

    private void beginSpill() {
        spill = new NavigationScratchIndex.StagedWrite(cacheMegabytes);
        spill.add("road-labels", residentLabels.entrySet().iterator(), entry -> NavigationScratchIndex.key(entry.getKey()),
            entry -> encode(entry.getValue()));
        spill.add("road-visits", residentFrontier.iterator(), RoadSearchStore::priority, visit -> encodeVisit(visit.point(), visit.generation()));
    }

    RoadVisit pollBest() throws IOException {
        writable();
        if (scratch == null) {
            var first = residentFrontier.poll();
            return first == null ? null : new RoadVisit(first.point(), residentLabels.get(first.point()), first.generation());
        }
        try {
            if (!frontier.isEmpty()) {
                var key = frontier.firstKey();
                byte[] bytes = frontier.remove(key);
                scratch.changed();
                try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
                    var point = uuid(input);
                    long generation = input.readLong();
                    var current = label(point);
                    if (current == null) throw new IOException("Road frontier has no label");
                    return new RoadVisit(point, current, generation);
                }
            }
            return null;
        } catch (IOException failure) {
            failed = true;
            throw failure;
        } catch (RuntimeException failure) {
            throw fail(failure);
        }
    }

    long retainedUnits() {
        return 1 + (residentBytes() + 7) / 8 + (scratch == null ? 0 : scratch.retainedUnits())
            + (spill == null ? 0 : spill.retainedUnits());
    }

    private void available() throws IOException {
        if (closed || failed) throw new IOException("Road search storage is unavailable");
    }

    private void writable() throws IOException {
        available();
        if (maintenancePending()) throw new IllegalStateException("Road maintenance must finish before writing");
    }

    private void releaseResident() {
        residentLabels = null;
        residentFrontier = null;
    }

    private IOException fail(Exception failure) {
        failed = true;
        return failure instanceof IOException io ? io : new IOException("Road search scratch operation failed", failure);
    }

    private static String priority(Queued visit) {
        return NavigationScratchIndex.orderedDouble(visit.lowerBound())
            + NavigationScratchIndex.orderedDouble(visit.connectorCost())
            + NavigationScratchIndex.key(visit.pointId()) + (visit.preferred() ? "0" : "1") + NavigationScratchIndex.key(visit.point())
            + NavigationScratchIndex.number(visit.generation());
    }

    private static byte[] encodeVisit(UUID point, long generation) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) {
            uuid(output, point);
            output.writeLong(generation);
        }
        return bytes.toByteArray();
    }

    private static byte[] encode(RoadLabel label) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) {
            output.writeDouble(label.score().totalCost());
            output.writeDouble(label.score().connectorCost());
            uuid(output, label.score().pointId());
            output.writeLong(label.generation());
            output.writeDouble(label.lowerBound());
            output.writeBoolean(label.preferred());
            output.writeBoolean(label.entry() != null);
            if (label.entry() != null) {
                var entry = label.entry();
                uuid(output, entry.point().id());
                position(output, entry.point().position());
                var binding = entry.point().binding();
                output.writeLong(binding.page().value());
                output.writeLong(binding.shard());
                output.writeInt(binding.localId());
                output.writeDouble(entry.cost());
            }
            output.writeBoolean(label.previous() != null);
            if (label.previous() != null) uuid(output, label.previous());
            output.writeBoolean(label.connection() != null);
            if (label.connection() != null) {
                var passage = label.connection();
                output.writeBoolean(passage.terminal());
                output.writeLong(passage.index());
                position(output, passage.from());
                position(output, passage.to());
                output.writeDouble(passage.cost());
                output.writeLong(passage.pieces());
                output.writeLong(passage.chunks());
                output.writeBoolean(passage.paged());
                output.writeLong(passage.firstPiece());
                if (passage.paged()) {
                    var origin = java.nio.ByteBuffer.allocate(PassageOrigin.BYTES);
                    PassageOrigin.write(origin, passage.origin());
                    output.write(origin.array());
                }
            }
        }
        return bytes.toByteArray();
    }

    private static RoadLabel decode(byte[] bytes) throws IOException {
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            var score = new AttachmentScore(input.readDouble(), input.readDouble(), uuid(input));
            long generation = input.readLong();
            double lowerBound = input.readDouble();
            boolean preferred = input.readBoolean();
            LocalConnectorSearch.Attachment entry = null;
            if (input.readBoolean()) {
                var point = new CompiledPathNetwork.Point(uuid(input), position(input),
                    new NavigationNodeRef(new NavigationPageId(input.readLong()), input.readLong(), input.readInt()));
                entry = new LocalConnectorSearch.Attachment(point, input.readDouble());
            }
            var previous = input.readBoolean() ? uuid(input) : null;
            var passage = input.readBoolean() ? readPassage(input) : null;
            if (generation < 1 || !Double.isFinite(lowerBound) || lowerBound < score.totalCost() || input.read() != -1)
                throw new IOException("Invalid road label record");
            return new RoadLabel(score, entry, previous, passage, generation, lowerBound, preferred);
        }
    }

    private static PathPassage readPassage(DataInputStream input) throws IOException {
        boolean terminal = input.readBoolean();
        long id = input.readLong();
        var from = position(input);
        var to = position(input);
        double cost = input.readDouble();
        long pieces = input.readLong(), chunks = input.readLong();
        boolean paged = input.readBoolean();
        long firstPiece = input.readLong();
        PassageOrigin origin = null;
        if (paged) {
            var encoded = input.readNBytes(PassageOrigin.BYTES);
            if (encoded.length != PassageOrigin.BYTES) throw new IOException("Incomplete road passage origin");
            origin = PassageOrigin.read(java.nio.ByteBuffer.wrap(encoded), id);
        }
        return new PathPassage(terminal, id, from, to, cost, pieces, chunks, paged, firstPiece, origin);
    }

    private static void uuid(DataOutputStream output, UUID id) throws IOException {
        output.writeLong(id.getMostSignificantBits());
        output.writeLong(id.getLeastSignificantBits());
    }

    private static UUID uuid(DataInputStream input) throws IOException { return new UUID(input.readLong(), input.readLong()); }
    private static void position(DataOutputStream output, Vec3 value) throws IOException {
        output.writeDouble(value.x);
        output.writeDouble(value.y);
        output.writeDouble(value.z);
    }
    private static Vec3 position(DataInputStream input) throws IOException { return new Vec3(input.readDouble(), input.readDouble(), input.readDouble()); }

    @Override public void close() throws IOException {
        if (closed) return;
        if (scratch != null) scratch.close();
        else if (spill != null) spill.close();
        releaseResident();
        spill = null;
        scratch = null;
        labels = frontier = null;
        closed = true;
    }
}
