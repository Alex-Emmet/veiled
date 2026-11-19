package net.methanium.veiled.map.cartography.model;


public record MapProjection(double originX, double originZ, double offsetX, double offsetY,
        double scaleX, double scaleY, double shearX, double shearY) {
    public MapProjection(double originX, double originZ, double offsetX, double offsetY, double scaleX, double scaleY) {
        this(originX, originZ, offsetX, offsetY, scaleX, scaleY, 0, 0);
    }
    public MapPoint project(double x, double z) {
        return new MapPoint(offsetX + (x - originX) * scaleX + (z - originZ) * shearX,
            offsetY + (x - originX) * shearY + (z - originZ) * scaleY);
    }

    public WorldXZ unproject(MapPoint point) {
        double determinant = scaleX * scaleY - shearX * shearY;
        double x = point.x() - offsetX, y = point.y() - offsetY;
        return new WorldXZ(originX + (x * scaleY - y * shearX) / determinant,
            originZ + (y * scaleX - x * shearY) / determinant);
    }

    public boolean valid() {
        if (!Double.isFinite(originX) || !Double.isFinite(originZ)
                || !Double.isFinite(offsetX) || !Double.isFinite(offsetY)) return false;
        double norm = Math.max(Math.max(Math.abs(scaleX), Math.abs(scaleY)),
            Math.max(Math.abs(shearX), Math.abs(shearY)));
        if (!Double.isFinite(norm) || norm < 1e-9 || norm > 1e9) return false;
        double determinant = scaleX / norm * (scaleY / norm) - shearX / norm * (shearY / norm);
        return Double.isFinite(determinant) && Math.abs(determinant) >= 1e-8;
    }

    public static final class InvalidProjectionException extends IllegalArgumentException {}

    public static MapProjection calibrate(java.util.List<WorldXZ> world, java.util.List<MapPoint> map) {
        if (world.size() == 2 && map.size() == 2) {
            var a = world.getFirst(); var target = map.getFirst();
            double x = world.getLast().x() - a.x(), z = world.getLast().z() - a.z();
            double u = map.getLast().x() - target.x(), v = map.getLast().y() - target.y();
            double length = x * x + z * z;
            if (!Double.isFinite(length) || length < 1e-8) throw new IllegalArgumentException("World anchors must be distinct");
            double scale = (u * x + v * z) / length, rotation = (v * x - u * z) / length;
            var projection = new MapProjection(a.x(), a.z(), target.x(), target.y(), scale, scale, -rotation, rotation);
            if (!projection.valid()) throw new InvalidProjectionException();
            return projection;
        }
        if (world.size() != 3 || map.size() != 3) throw new IllegalArgumentException("Three calibration pairs required");
        var a = world.get(0); var target = map.get(0);
        double bx = world.get(1).x() - a.x(), bz = world.get(1).z() - a.z();
        double cx = world.get(2).x() - a.x(), cz = world.get(2).z() - a.z();
        double norm = Math.max(Math.max(Math.abs(bx), Math.abs(bz)), Math.max(Math.abs(cx), Math.abs(cz)));
        if (!Double.isFinite(norm) || norm == 0) throw new IllegalArgumentException("Invalid calibration points");
        bx /= norm; bz /= norm; cx /= norm; cz /= norm;
        double determinant = bx * cz - cx * bz;
        if (Math.abs(determinant) < 1e-8) throw new IllegalArgumentException("Calibration points are nearly collinear");
        double ux = map.get(1).x() - target.x(), uy = map.get(1).y() - target.y();
        double vx = map.get(2).x() - target.x(), vy = map.get(2).y() - target.y();
        var projection = new MapProjection(a.x(), a.z(), target.x(), target.y(),
            (ux * cz - vx * bz) / determinant / norm, (vy * bx - uy * cx) / determinant / norm,
            (vx * bx - ux * cx) / determinant / norm, (uy * cz - vy * bz) / determinant / norm);
        if (!projection.valid()) throw new InvalidProjectionException();
        return projection;
    }
}
