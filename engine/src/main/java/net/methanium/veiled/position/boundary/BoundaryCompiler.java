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
    private static final int CACHE_SIZE = 32;

    private final BoundaryGeometryContract contract;
    private final LinkedHashMap<PlayArea, BoundaryShape> cache = new LinkedHashMap<>(CACHE_SIZE, 0.75f, true);

    public BoundaryCompiler() {
        this(BoundaryGeometryContract.V1);
    }

    public BoundaryCompiler(BoundaryGeometryContract contract) {
        this.contract = Objects.requireNonNull(contract);
    }

    public CompiledBoundaryVolume compile(BoundaryVolume volume) {
        return new CompiledBoundaryVolume(volume, contract, shape(volume.geometry()));
    }

    public CompiledMovementPlan compile(List<BoundaryVolume> volumes) {
        var sources = List.copyOf(volumes);
        if (sources.size() > BoundaryLimits.MAX_VOLUMES) {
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
            var shape = shape(volume.geometry());
            planes += shape.planes().size();
            cells += shape.cells();
            if (planes > BoundaryLimits.MAX_PLAN_PLANES || cells > contract.maxPolygonOutsideCells()) {
                throw new IllegalArgumentException("Movement plan exceeds geometry budget");
            }
            compiled.add(new CompiledBoundaryVolume(volume, contract, shape));
        }
        return new CompiledMovementPlan(contract, compiled);
    }

    // A compiler owns a bounded cache for its fixed contract. Identical source shapes can share primitives.
    private synchronized BoundaryShape shape(PlayArea geometry) {
        var shape = cache.computeIfAbsent(geometry, source -> switch (source) {
            case CircularPlayArea circle -> BoundaryShape.circle(circle, contract);
            case RectangleArea rectangle -> BoundaryShape.rectangle(rectangle, contract.contactSkin());
            case PolygonArea polygon -> BoundaryShape.polygon(polygon, contract);
        });
        if (cache.size() > CACHE_SIZE) {
            cache.pollFirstEntry();
        }
        return shape;
    }
}
