package net.methanium.veiled.position.boundary;

import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.model.geometry.RectangleArea;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

public final class BoundaryCompiler {
    private static final long CACHE_BYTES = 4L * 1024 * 1024;
    private static final BoundaryCompiler V1 = new BoundaryCompiler(BoundaryGeometryContract.V1);
    private static final BoundaryCompiler V2 = new BoundaryCompiler(BoundaryGeometryContract.V2);

    private final BoundaryGeometryContract contract;
    private final LinkedHashMap<PlayArea, BoundaryPrimitive> cache = new LinkedHashMap<>(16, 0.75f, true);
    private long cachedBytes;

    public BoundaryCompiler() {
        this(BoundaryGeometryContract.V1);
    }

    public BoundaryCompiler(BoundaryGeometryContract contract) {
        this.contract = Objects.requireNonNull(contract);
    }

    public static BoundaryCompiler forContract(BoundaryGeometryContract contract) {
        if (BoundaryGeometryContract.V1.equals(contract)) return V1;
        if (BoundaryGeometryContract.V2.equals(contract)) return V2;
        return new BoundaryCompiler(contract);
    }

    public static CompiledMovementPlan compileSnapshot(BoundarySnapshot snapshot) {
        return forContract(snapshot.contract()).compile(snapshot.volumes());
    }

    public CompiledBoundaryVolume compile(BoundaryVolume volume) {
        return new CompiledBoundaryVolume(volume, contract, shape(volume.geometry()));
    }

    public CompiledMovementPlan compile(List<BoundaryVolume> volumes) {
        return compile(volumes, null);
    }

    public static CompiledMovementPlan compileSnapshot(BoundarySnapshot snapshot, CompiledBoundaryVolume prepared) {
        return forContract(snapshot.contract()).compile(snapshot.volumes(), prepared);
    }

    private CompiledMovementPlan compile(List<BoundaryVolume> volumes, CompiledBoundaryVolume prepared) {
        var sources = List.copyOf(volumes);
        if (contract.compilerVersion() == BoundaryLimits.COMPILER_VERSION && sources.size() > BoundaryLimits.MAX_VOLUMES) {
            throw new IllegalArgumentException("Too many boundary volumes");
        }

        var ids = new HashSet<String>();
        var compiled = new ArrayList<CompiledBoundaryVolume>(sources.size());
        int planes = 0;
        int cells = 0;
        for (var volume : sources) {
            if (!ids.add(volume.id())) {
                throw new IllegalArgumentException("Duplicate boundary identity");
            }
            if (prepared != null && prepared.source().equals(volume) && prepared.contract().equals(contract)
                    && contract.compilerVersion() == BoundaryGeometryContract.INDEXED_GEOMETRY_VERSION) {
                compiled.add(prepared);
                continue;
            }
            var shape = shape(volume.geometry());
            if (contract.compilerVersion() == BoundaryLimits.COMPILER_VERSION && shape instanceof BoundaryShape legacy) {
                planes += legacy.planes().size();
                cells += legacy.cells();
            }
            if (planes > BoundaryLimits.MAX_PLAN_PLANES || cells > contract.maxPolygonOutsideCells()) {
                throw new IllegalArgumentException("Movement plan exceeds geometry budget");
            }
            compiled.add(new CompiledBoundaryVolume(volume, contract, shape));
        }
        return new CompiledMovementPlan(contract, compiled);
    }

    // A compiler owns a bounded cache for its fixed contract. Identical source shapes can share primitives.
    private BoundaryPrimitive shape(PlayArea geometry) {
        synchronized (cache) {
            var existing = cache.get(geometry);
            if (existing != null) return existing;
        }
        BoundaryPrimitive shape = switch (geometry) {
            case CircularPlayArea circle -> contract.compilerVersion() == BoundaryGeometryContract.INDEXED_GEOMETRY_VERSION
                ? BoundaryCircle.compile(circle, contract.contactSkin()) : BoundaryShape.circle(circle, contract);
            case RectangleArea rectangle -> BoundaryShape.rectangle(rectangle, contract.contactSkin());
            case PolygonArea polygon -> contract.compilerVersion() == BoundaryGeometryContract.INDEXED_GEOMETRY_VERSION
                ? BoundaryIndexedPolygon.compile(polygon, contract.contactSkin()) : BoundaryShape.polygon(polygon, contract);
        };
        long bytes = shape.estimatedBytes();
        if (bytes > CACHE_BYTES) return shape;
        synchronized (cache) {
            var existing = cache.putIfAbsent(geometry, shape);
            if (existing != null) return existing;

            while (cachedBytes > CACHE_BYTES - bytes) {
                cachedBytes -= cache.pollFirstEntry().getValue().estimatedBytes();
            }
            cachedBytes += bytes;
            return shape;
        }
    }
}
