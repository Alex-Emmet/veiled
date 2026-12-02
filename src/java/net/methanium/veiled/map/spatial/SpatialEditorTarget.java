package net.methanium.veiled.map.spatial;

public record SpatialEditorTarget(Kind kind, String id) {
    public enum Kind { LOCATION, TRIGGER_VOLUME }
    public SpatialEditorTarget { java.util.Objects.requireNonNull(kind); SpatialMetadata.requireId(id); }
    public static SpatialEditorTarget fromPath(String path) {
        for (var kind : Kind.values()) {
            String prefix = kind == Kind.LOCATION ? "spatial.locations[" : "spatial.triggerVolumes[";
            if (!path.startsWith(prefix)) continue;
            int end = path.indexOf(']', prefix.length());
            if (end > prefix.length()) return new SpatialEditorTarget(kind, path.substring(prefix.length(), end));
        }
        return null;
    }
}
