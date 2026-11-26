package net.methanium.veiled.map.cartography.model;

public record MapPlayerMarker(MapPoint position, double heading, Presence presence) {
    public enum Presence { INSIDE, OUTSIDE, UNCONFIGURED }

    public static MapPlayerMarker of(MapPage page, double x, double y, double z, double yaw) {
        var presence = page.worldRegions().isEmpty() ? Presence.UNCONFIGURED
            : page.worldRegions().stream().anyMatch(region -> region.contains(x, y, z)) ? Presence.INSIDE : Presence.OUTSIDE;
        return of(page, x, z, yaw, presence);
    }

    public static MapPlayerMarker of(MapPage page, double x, double z, double yaw, Presence presence) {
        var projected = page.projection().project(x, z);
        double radians = Math.toRadians(yaw);
        var forward = page.projection().project(x - Math.sin(radians), z + Math.cos(radians));
        // Keep an off-page position discoverable at the nearest page edge.
        var position = new MapPoint(Math.clamp(projected.x(), 0, page.width()), Math.clamp(projected.y(), 0, page.height()));
        return new MapPlayerMarker(position, Math.atan2(forward.y() - projected.y(), forward.x() - projected.x()), presence);
    }
}
