package net.methanium.veiled.client.boundary;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

record BoundaryRenderIndex(BoundaryContour contour, Node root) {
    private static final int LEAF_SIZE = 16;
    private static final int MAX_VISIBLE_WALLS = 4096;

    static BoundaryRenderIndex build(BoundaryContour contour) {
        var walls = new ArrayList<>(contour.walls());
        return new BoundaryRenderIndex(contour, walls.isEmpty() ? null : Node.build(walls));
    }

    List<BoundaryContour.Wall> query(double minX, double minZ, double maxX, double maxZ) {
        var result = new ArrayList<BoundaryContour.Wall>();
        if (root != null) root.query(minX, minZ, maxX, maxZ, result);
        return result;
    }

    record Node(double minX, double minZ, double maxX, double maxZ, Node first, Node second,
            List<BoundaryContour.Wall> walls) {
        private static Node build(List<BoundaryContour.Wall> walls) {
            double minX = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
            for (var wall : walls) {
                minX = Math.min(minX, Math.min(wall.ax(), wall.bx()));
                minZ = Math.min(minZ, Math.min(wall.az(), wall.bz()));
                maxX = Math.max(maxX, Math.max(wall.ax(), wall.bx()));
                maxZ = Math.max(maxZ, Math.max(wall.az(), wall.bz()));
            }
            if (walls.size() <= LEAF_SIZE) return new Node(minX, minZ, maxX, maxZ, null, null, List.copyOf(walls));

            walls.sort(maxX - minX >= maxZ - minZ
                ? Comparator.comparingDouble(wall -> wall.ax() / 2 + wall.bx() / 2)
                : Comparator.comparingDouble(wall -> wall.az() / 2 + wall.bz() / 2));
            int middle = walls.size() / 2;
            return new Node(minX, minZ, maxX, maxZ, build(walls.subList(0, middle)),
                build(walls.subList(middle, walls.size())), List.of());
        }

        private void query(double x0, double z0, double x1, double z1, List<BoundaryContour.Wall> result) {
            if (result.size() >= MAX_VISIBLE_WALLS || x0 > maxX || z0 > maxZ || x1 < minX || z1 < minZ) return;
            if (first != null) {
                first.query(x0, z0, x1, z1, result);
                second.query(x0, z0, x1, z1, result);
                return;
            }
            for (var wall : walls) {
                if (Math.max(wall.ax(), wall.bx()) < x0 || Math.max(wall.az(), wall.bz()) < z0
                        || Math.min(wall.ax(), wall.bx()) > x1 || Math.min(wall.az(), wall.bz()) > z1) continue;
                result.add(wall);
                if (result.size() == MAX_VISIBLE_WALLS) return;
            }
        }
    }
}
