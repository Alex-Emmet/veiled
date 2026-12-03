package net.methanium.veiled.position.boundary;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import net.methanium.veiled.map.model.geometry.PolygonArea;

public final class PreparedBoundaryPolygon {
    private PreparedBoundaryPolygon() {}

    public static void write(DataOutput output, CompiledBoundaryVolume boundary) throws IOException {
        if (!(boundary.shape() instanceof BoundaryIndexedPolygon polygon)) {
            throw new IOException("Expected an indexed boundary polygon");
        }
        var solids = polygon.outside().orderedLeaves();
        output.writeInt(solids.size());
        for (var solid : solids) {
            output.writeDouble(solid.minX());
            output.writeDouble(solid.minZ());
            output.writeDouble(solid.maxX());
            output.writeDouble(solid.maxZ());
        }
    }

    public static CompiledBoundaryVolume read(DataInput input, BoundaryVolume source, BoundaryGeometryContract contract,
            Runnable checkpoint) throws IOException {
        if (!(source.geometry() instanceof PolygonArea polygon)
                || contract.compilerVersion() != BoundaryGeometryContract.INDEXED_GEOMETRY_VERSION) {
            throw new IOException("Expected an indexed boundary polygon source");
        }
        try {
            var local = BoundaryShape.localPolygon(polygon, contract.contactSkin());
            var xs = local.xs();
            var zs = local.zs();
            long cells = (xs.length - 1L) * (zs.length - 1L);
            int count = input.readInt();
            if (count < 0 || count > cells) throw new IOException("Invalid prepared boundary polygon solid count");

            var solids = new ArrayList<BoundaryBox>();
            for (int i = 0; i < count; i++) {
                checkpoint.run();
                var box = new BoundaryBox(input.readDouble(), input.readDouble(), input.readDouble(), input.readDouble());
                if (Arrays.binarySearch(xs, box.minX()) < 0 || Arrays.binarySearch(xs, box.maxX()) < 0
                        || Arrays.binarySearch(zs, box.minZ()) < 0 || Arrays.binarySearch(zs, box.maxZ()) < 0) {
                    throw new IOException("Prepared boundary polygon solid is off the source grid");
                }
                solids.add(box);
            }

            return new CompiledBoundaryVolume(source, contract, BoundaryIndexedPolygon.restore(local, solids));
        } catch (IllegalArgumentException failure) {
            throw new IOException("Invalid prepared boundary polygon", failure);
        }
    }

    public static boolean equivalent(CompiledBoundaryVolume actual, CompiledBoundaryVolume expected) {
        if (actual == null || expected == null) return actual == expected;
        if (!actual.source().equals(expected.source()) || !actual.contract().equals(expected.contract())) return false;
        if (expected.shape() instanceof BoundaryIndexedPolygon polygon) {
            return actual.shape() instanceof BoundaryIndexedPolygon restored
                && restored.outside().orderedLeaves().equals(polygon.outside().orderedLeaves());
        }
        return actual.shape().equals(expected.shape());
    }
}
