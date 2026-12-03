package net.methanium.veiled.infrastructure.navigation.path;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.TreeMap;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex;
import net.minecraft.world.phys.Vec3;
import org.h2.mvstore.MVMap;

final class RoadSearchStore implements AutoCloseable {
    enum Admission { ACCEPTED, UNCHANGED }
    record RoadLabel(AttachmentScore score, LocalConnectorSearch.Attachment entry, UUID previous, PathPassage connection,
            long generation, double lowerBound, boolean preferred) {}
    record RoadVisit(UUID point, RoadLabel label, long generation) {}

    private NavigationScratchIndex scratch;
    private MVMap<String, byte[]> labels, frontier;
    private boolean failed, closed;
    private final int cacheMegabytes;
    private final HashMap<UUID, RoadLabel> residentLabels;
    private final TreeMap<String, RoadVisit> residentFrontier;

    RoadSearchStore() { this(40_000, 80_000); }

    RoadSearchStore(int labels, int frontier) {
        this(labels, frontier, false);
    }

    RoadSearchStore(int labels, int frontier, boolean bounded) {
        if (labels < 1 || frontier < 1) throw new IllegalArgumentException("Invalid road resident allowance");
        cacheMegabytes = (int) Math.max(1, Math.min(8, ((long) Math.min(labels, frontier) * 512 + 1_048_575) / 1_048_576));
        residentLabels = bounded ? new HashMap<>() : null;
        residentFrontier = bounded ? new TreeMap<>() : null;
    }

    private void ready() throws IOException {
        if (closed || failed) throw new IOException("Road search storage is unavailable");
        if (scratch != null) return;
        try {
            scratch = new NavigationScratchIndex(Path.of(System.getProperty("java.io.tmpdir")), cacheMegabytes);
            labels = scratch.map("labels");
            frontier = scratch.map("frontier");
        } catch (RuntimeException failure) {
            failed = true;
            throw new IOException("Could not open road search storage", failure);
        }
    }

    RoadLabel label(UUID point) throws IOException {
        if (closed) throw new IOException("Road search storage is unavailable");
        if (residentLabels != null) return residentLabels.get(point);
        ready();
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
        var previous = label(point);
        if (previous != null && next.score().compareTo(previous.score()) >= 0) return Admission.UNCHANGED;
        long generation = previous == null ? 1 : Math.incrementExact(previous.generation());
        var installed = new RoadLabel(next.score(), next.entry(), next.previous(), next.connection(), generation,
            next.lowerBound(), next.preferred());
        if (residentLabels != null) {
            if (previous != null) residentFrontier.remove(priority(point, previous));
            residentFrontier.put(priority(point, installed), new RoadVisit(point, installed, generation));
            residentLabels.put(point, installed);
            return Admission.ACCEPTED;
        }

        var bytes = encode(installed);
        try {
            frontier.put(priority(point, installed), encodeVisit(point, generation));
            labels.put(NavigationScratchIndex.key(point), bytes);
            scratch.changed();
            return Admission.ACCEPTED;
        } catch (RuntimeException failure) {
            throw fail(failure);
        }
    }

    RoadVisit pollBest() throws IOException {
        if (closed) throw new IOException("Road search storage is unavailable");
        if (residentFrontier != null) {
            var first = residentFrontier.pollFirstEntry();
            return first == null ? null : first.getValue();
        }
        ready();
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
        if (residentLabels != null) return 1 + 20L * residentLabels.size() + 12L * residentFrontier.size();
        return scratch == null ? 1 : scratch.retainedUnits();
    }

    private IOException fail(RuntimeException failure) {
        failed = true;
        return new IOException("Road search scratch operation failed", failure);
    }

    private static String priority(UUID point, RoadLabel label) {
        var score = label.score();
        return NavigationScratchIndex.orderedDouble(label.lowerBound())
            + NavigationScratchIndex.orderedDouble(score.connectorCost())
            + NavigationScratchIndex.key(score.pointId()) + (label.preferred() ? "0" : "1") + NavigationScratchIndex.key(point)
            + NavigationScratchIndex.number(label.generation());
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
        if (!closed && scratch != null) scratch.close();
        if (residentLabels != null) {
            residentLabels.clear();
            residentFrontier.clear();
        }
        closed = true;
    }
}
