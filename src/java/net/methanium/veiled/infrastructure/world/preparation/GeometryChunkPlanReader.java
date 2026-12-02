package net.methanium.veiled.infrastructure.world.preparation;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.minecraft.world.level.ChunkPos;

/** A detached geometry cursor, with no world access or coverage-sized coordinate index. */
final class GeometryChunkPlanReader implements ChunkPlanReader {
    private final ChunkPlanIdentity identity;
    private final List<Set<Long>> markers;
    private final Iterator<Long> background;
    private final ChunkMarkerSpool spool = new ChunkMarkerSpool();
    private long backgroundOrdinal;
    private boolean spooled;
    private final PlayArea area;
    private final Set<Long> excluded;
    private final int minX, maxX, minZ, maxZ;
    private final EnumSet<ChunkPriority> sealed = EnumSet.noneOf(ChunkPriority.class);
    private Iterator<Long> marker;
    private int priority;
    private long x, z, ordinal;
    private boolean markersFinished, exhausted, closed;

    GeometryChunkPlanReader(ChunkPlanIdentity identity, Set<Long> initial, Set<Long> phase,
            Iterable<Long> background, PlayArea area) {
        this(identity, initial, phase, background, area, Set.of());
    }

    GeometryChunkPlanReader(ChunkPlanIdentity identity, Set<Long> initial, Set<Long> phase,
            Iterable<Long> background, PlayArea area, Set<Long> excluded) {
        this.identity = identity;
        this.excluded = Set.copyOf(excluded);
        this.markers = List.of(Set.copyOf(initial), Set.copyOf(phase));
        this.background = background.iterator();
        this.area = area;
        if (area == null) {
            minX = minZ = 0;
            maxX = maxZ = -1;
        } else {
            var bounds = area.bounds();
            minX = chunk(bounds.minX()); maxX = chunk(bounds.maxX());
            minZ = chunk(bounds.minZ()); maxZ = chunk(bounds.maxZ());
        }
        x = minX; z = minZ;
        marker = markers.getFirst().stream().sorted().iterator();
    }

    private static int chunk(double value) { return ((int) Math.floor(value)) >> 4; }

    @Override public ChunkPlanPage next(int candidateBudget, int resultBudget, IoCancellation cancellation) throws IOException {
        if (closed) throw new IllegalStateException("Plan reader is closed");
        cancellation.check();
        if (candidateBudget < 1 || resultBudget < 1) throw new IllegalArgumentException("Page budgets must be positive");
        var entries = new ArrayList<PlannedChunk>(Math.min(candidateBudget, resultBudget));
        int examined = 0;
        while (!exhausted && examined < candidateBudget && entries.size() < resultBudget) {
            cancellation.check();
            if (!markersFinished) {
                if (priority == 2) {
                    if (!spooled) {
                        if (background.hasNext()) {
                            spool.add(background.next(), cancellation);
                            examined++;
                            continue;
                        }
                        spool.finish(cancellation);
                        spooled = true;
                    }
                    if (backgroundOrdinal < spool.size()) {
                        long packed = spool.get(backgroundOrdinal++);
                        examined++;
                        if (!excluded.contains(packed) && markers.stream().noneMatch(group -> group.contains(packed)))
                            entries.add(new PlannedChunk(packed, ChunkPriority.BACKGROUND));
                        continue;
                    }
                    markersFinished = true;
                } else {
                    if (marker.hasNext()) {
                        long packed = marker.next();
                        examined++;
                        boolean earlier = false;
                        for (int i = 0; i < priority; i++) earlier |= markers.get(i).contains(packed);
                        if (!earlier && !excluded.contains(packed))
                            entries.add(new PlannedChunk(packed, ChunkPriority.values()[priority]));
                        continue;
                    }
                    sealed.add(ChunkPriority.values()[priority++]);
                    if (priority < 2) marker = markers.get(priority).stream().sorted().iterator();
                    continue;
                }
            }
            if (x > maxX || z > maxZ) {
                exhausted = true;
                sealed.addAll(EnumSet.allOf(ChunkPriority.class));
                continue;
            }
            int candidateX = (int) x, candidateZ = (int) z;
            if (++z > maxZ) { z = minZ; x++; }
            examined++;
            long packed = ChunkPos.pack(candidateX, candidateZ);
            if (area.intersectsChunk(candidateX, candidateZ) && !excluded.contains(packed)
                    && markers.stream().noneMatch(group -> group.contains(packed)) && !spool.contains(packed))
                entries.add(new PlannedChunk(packed, ChunkPriority.BACKGROUND));
        }
        return new ChunkPlanPage(identity, ordinal++, exhausted ? PlanAvailability.EXHAUSTED : PlanAvailability.PAGE,
            entries, examined, sealed);
    }

    @Override public void close() throws IOException { closed = true; spool.close(); }
}
