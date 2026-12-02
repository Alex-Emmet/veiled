package net.methanium.veiled.relay;

interface CatalogueObservations {
    enum Route { READINESS, MAP_FAMILIES, MAP_INDEX, MAP_RELEASE, MAP_PACKAGE, MAP_PREVIEW, MAP_MEDIA, UNKNOWN }

    CatalogueObservations NONE = new CatalogueObservations() { };

    default void rejected(Route route) { }
    default void completed(Route route, int status, long durationNanos, long bytesWritten, boolean delivered) { }
    default void failed(Route route, Throwable failure) { }

    static Route classify(String uri) {
        int query = uri.indexOf('?');
        String path = query < 0 ? uri : uri.substring(0, query);
        if (path.equals("/ready")) return Route.READINESS;
        if (path.equals("/v3/map-families") || path.equals("/v4/map-families") || path.equals("/v5/map-families")
                || path.startsWith("/v4/map-release-family/") || path.startsWith("/v5/map-release-family/")
                || path.equals("/v6/map-families") || path.equals("/v6/map-family-versions")
                || path.startsWith("/v6/map-versions/")) return Route.MAP_FAMILIES;
        if (path.equals("/v1/maps") || path.equals("/v2/maps") || path.equals("/v3/maps") || path.equals("/v6/map-versions"))
            return Route.MAP_INDEX;
        if (path.startsWith("/v6/map-releases/")) return Route.MAP_RELEASE;
        String[] parts = path.split("/", -1);
        if (parts.length != 4 || !parts[1].equals("v1") && !parts[1].equals("v2") && !parts[1].equals("v3")) return Route.UNKNOWN;
        return switch (parts[2]) {
            case "map-releases" -> Route.MAP_RELEASE;
            case "map-packages" -> Route.MAP_PACKAGE;
            case "map-previews", "map-preview-pages", "map-preview-archives" -> Route.MAP_PREVIEW;
            case "map-media" -> Route.MAP_MEDIA;
            default -> Route.UNKNOWN;
        };
    }
}
