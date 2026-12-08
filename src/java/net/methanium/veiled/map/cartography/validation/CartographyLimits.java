package net.methanium.veiled.map.cartography.validation;

public final class CartographyLimits {
    public static final int PAGES = 64;
    public static final int PAGE_HEADER_WINDOW = 24;
    public static final int ELEMENTS = 2048;
    public static final int ACTION_BYTES = 24576;
    public static final int PIXEL_SPANS = 262144;
    public static final int TERRAIN_CELLS_PER_ACTION = 4096;
    public static final int HOTSPOTS = 256;
    public static final int POLYGON_VERTICES = 64;
    public static final int WORLD_REGIONS = 128;
    public static final int LABEL_LENGTH = 256;
    public static final int NAME_LENGTH = 80;
    public static final int ID_LENGTH = 80;
    public static final int HISTORICAL_PAGE_DIMENSION = 8192;
    public static final int PAGE_DIMENSION = Integer.MAX_VALUE - 31;
    public static final int DOCUMENT_BYTES = 4 * 1024 * 1024;
    public static final int FRAGMENT_BYTES = 16384;
    public static final int FRAGMENTS = DOCUMENT_BYTES / FRAGMENT_BYTES;
    public static final int ACTIVE_TRANSFERS = 1;

    private CartographyLimits() {}
}
