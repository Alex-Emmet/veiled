package net.methanium.veiled.map.cartography.model;

public record MapWorldRegion(String id, String name, int minX, int minY, int minZ, int maxX, int maxY,
        int maxZ, int priority, java.util.List<MapPoint> footprint) {
    public MapWorldRegion { footprint = footprint == null ? java.util.List.of() : java.util.List.copyOf(footprint); }
    public MapWorldRegion(String id, String name, int minX, int minY, int minZ, int maxX, int maxY, int maxZ, int priority) {
        this(id, name, minX, minY, minZ, maxX, maxY, maxZ, priority, java.util.List.of());
    }
    public MapWorldRegion(String id, int minX, int minY, int minZ, int maxX, int maxY, int maxZ, int priority) {
        this(id, id, minX, minY, minZ, maxX, maxY, maxZ, priority);
    }
    public boolean contains(double x, double y, double z) {
        return x >= minX && x < maxX && y >= minY && y < maxY && z >= minZ && z < maxZ
            && (footprint.isEmpty() || MapPolygons.contains(footprint, new MapPoint(x, z)));
    }

    public boolean overlaps(MapWorldRegion other) {
        if (!(minX < other.maxX && maxX > other.minX && minY < other.maxY
            && maxY > other.minY && minZ < other.maxZ && maxZ > other.minZ)) return false;
        var a = outline(); var b = other.outline();
        if (a.stream().anyMatch(p -> MapPolygons.contains(b, p)) || b.stream().anyMatch(p -> MapPolygons.contains(a, p))) return true;
        for (int i = 0; i < a.size(); i++) for (int j = 0; j < b.size(); j++)
            if (MapPolygons.intersects(a.get(i), a.get((i + 1) % a.size()), b.get(j), b.get((j + 1) % b.size()))) return true;
        return false;
    }
    public java.util.List<MapPoint> outline() {
        return footprint.isEmpty() ? java.util.List.of(new MapPoint(minX, minZ), new MapPoint(maxX, minZ), new MapPoint(maxX, maxZ), new MapPoint(minX, maxZ)) : footprint;
    }
}
