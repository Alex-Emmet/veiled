package net.methanium.veiled.hosting.catalogue.archive;

public record PackagePreview(String path, String encoding, String initialPageId) {
    public static final String CARTOGRAPHY = "veiled-cartography-wire-v1";
    public PackagePreview {
        if (!"preview/cartography.bin".equals(path) || !CARTOGRAPHY.equals(encoding)
                || initialPageId == null || initialPageId.isBlank() || initialPageId.length() > 128) {
            throw new IllegalArgumentException("Unsupported preview");
        }
    }
}
