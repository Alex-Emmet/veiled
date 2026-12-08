package net.methanium.veiled.infrastructure.navigation.search;

import java.io.Closeable;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class PhysicalRouteWitness implements Closeable {
    private record Passage(TraversalType traversal, List<Vec3> points) {}

    private final Path path;
    private final RandomAccessFile file;
    private final Vec3 origin;
    private Vec3 end;
    private long records, writeOffset, readOffset, readRecords;
    private boolean sealed;
    private Passage passage;
    private int pointOffset;
    private RouteWindow preceding;
    private RouteWindowBuilder display;

    PhysicalRouteWitness(Path directory, Vec3 origin) throws IOException {
        this.origin = origin;
        end = origin;
        path = Files.createTempFile(directory, "veiled-navigation-witness-", ".tmp");
        try {
            file = new RandomAccessFile(path.toFile(), "rw");
        } catch (IOException | RuntimeException failure) {
            try { Files.deleteIfExists(path); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    void append(NavigationNodeRef source, NavigationNodeRef target, TraversalType traversal,
            List<Vec3> points, List<BlockPos> portals, Runnable checkpoint) throws IOException {
        if (sealed) throw new IllegalStateException("Physical witness is sealed");
        if (points.isEmpty() || points.size() > NavigationRoute.MAX_WAYPOINTS || portals.size() > 16)
            throw new IOException("Invalid physical witness passage");
        checkpoint.run();
        file.seek(writeOffset);
        writeRef(source);
        writeRef(target);
        file.writeByte(traversal.id());
        file.writeInt(points.size());
        file.writeInt(portals.size());
        writePoint(end);
        for (var point : points) {
            checkpoint.run();
            writePoint(point);
        }
        for (var portal : portals) file.writeLong(portal.asLong());
        long nextOffset = file.getFilePointer();
        long nextRecords = Math.incrementExact(records);
        end = points.getLast();
        writeOffset = nextOffset;
        records = nextRecords;
    }

    void append(NavigationNodeRef source, NavigationPage.Arc arc, Runnable checkpoint) throws IOException {
        append(source, arc.target(), arc.traversal(), arc.passage(), arc.portals(), checkpoint);
    }

    void seal() { sealed = true; }
    long retainedUnits() { return 1L + (display == null ? 0 : display.retainedUnits()) + (passage == null ? 0 : passage.points().size()); }

    RouteWindow advance(RouteWindow previous, int budget, NavigationDeadline deadline) throws IOException {
        if (!sealed) throw new IllegalStateException("Physical witness is not sealed");
        if (previous != preceding) throw new IllegalArgumentException("Stale physical witness window");
        if (display == null) display = new RouteWindowBuilder(origin, previous);
        for (int work = 0; work < budget && deadline.canStartStep(); work++) {
            deadline.recordWork(1);
            if (passage == null) {
                if (readRecords == records) return finish(true);
                file.seek(readOffset);
                readRef();
                readRef();
                var traversal = TraversalType.fromId(file.readUnsignedByte());
                int count = file.readInt(), portals = file.readInt();
                if (count <= 0 || count > NavigationRoute.MAX_WAYPOINTS || portals < 0 || portals > 16)
                    throw new IOException("Invalid physical witness record");
                if (!readPoint().equals(display.end())) throw new IOException("Discontinuous physical witness");
                var points = new ArrayList<Vec3>(count);
                for (int i = 0; i < count; i++) {
                    deadline.checkpoint().run();
                    points.add(readPoint());
                }
                for (int i = 0; i < portals; i++) file.readLong();
                readOffset = file.getFilePointer();
                readRecords = Math.incrementExact(readRecords);
                passage = new Passage(traversal, points);
            }
            if (display.full()) return finish(false);
            display.append(passage.points().get(pointOffset++), passage.traversal());
            if (pointOffset == passage.points().size()) {
                passage = null;
                pointOffset = 0;
            }
        }
        return null;
    }

    private RouteWindow finish(boolean last) {
        preceding = display.finish(last);
        display = null;
        return preceding;
    }

    private void writeRef(NavigationNodeRef ref) throws IOException {
        file.writeLong(ref.page().value());
        file.writeLong(ref.shard());
        file.writeInt(ref.localId());
    }

    private NavigationNodeRef readRef() throws IOException {
        return new NavigationNodeRef(new NavigationPageId(file.readLong()), file.readLong(), file.readInt());
    }

    private void writePoint(Vec3 point) throws IOException {
        file.writeDouble(point.x);
        file.writeDouble(point.y);
        file.writeDouble(point.z);
    }

    private Vec3 readPoint() throws IOException {
        return new Vec3(file.readDouble(), file.readDouble(), file.readDouble());
    }

    @Override public void close() throws IOException {
        try (Closeable cleanup = () -> Files.deleteIfExists(path); var handle = file) {
            passage = null;
            display = null;
        }
    }
}
