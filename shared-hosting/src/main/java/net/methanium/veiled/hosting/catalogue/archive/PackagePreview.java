package net.methanium.veiled.hosting.catalogue.archive;

public record PackagePreview(String path, String encoding, String initialPageId) {
    public static final String LEGACY_PATH = "preview/cartography.bin";
    public static final String CARTOGRAPHY = "veiled-cartography-wire-v2";
    public PackagePreview {
        boolean legacy = LEGACY_PATH.equals(path) && CARTOGRAPHY.equals(encoding);
        boolean paged = CartographyPreviewPages.ROOT_PATH.equals(path) && CartographyPreviewPages.FORMAT.equals(encoding);
        if (!(legacy || paged)
                || initialPageId == null || initialPageId.isBlank() || initialPageId.length() > 128) {
            throw new IllegalArgumentException("Unsupported preview");
        }
    }

    public boolean paged() { return CartographyPreviewPages.FORMAT.equals(encoding); }
}
