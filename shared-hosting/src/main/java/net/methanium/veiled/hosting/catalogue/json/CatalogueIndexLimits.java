package net.methanium.veiled.hosting.catalogue.json;

public final class CatalogueIndexLimits {
    public static final int INDEX_BYTES = 8 * 1024 * 1024;
    public static final int RELEASE_BYTES = 128 * 1024;
    public static final int FAMILY_COUNT = 10_000;
    public static final int RELEASE_COUNT = 10_000;

    private CatalogueIndexLimits() {}
}
