package net.methanium.veiled.spatial.navigation.format;

import net.methanium.veiled.spatial.navigation.path.RoadAssetKeyCodec;

public final class NavigationFormat {
    public static final int FRAGMENT_BYTES = 16384;
    public static final int PRELOAD_PAGE_BYTES = 256 * 1024;
    public static final int MAX_LEGACY_BYTES = 64 * 1024 * 1024;
    public static final int MAX_PAGE_BYTES = 24 << 20;
    public static final int MAX_PHYSICAL_PAGE_BYTES = 128 << 10;
    public static final int MAX_ROAD_PAGE_BYTES = 64 << 10;
    public static final int MAX_PATH_ASSET_BYTES = 16 << 20;
    public static final int HASH_BYTES = 32;
    public static final int REFERENCE_BYTES = Long.BYTES + Integer.BYTES + HASH_BYTES;
    public static final int PAGE_DESCRIPTOR_BYTES = Long.BYTES * 2 + Integer.BYTES * 3 + HASH_BYTES;
    public static final int PAGE_LEAF_BYTES = 1 + PAGE_DESCRIPTOR_BYTES;
    public static final int PAGE_BRANCH_BYTES = 1 + Long.BYTES + REFERENCE_BYTES * 2;
    public static final int PAGE_DIRECTORY_DEPTH = Long.SIZE - 1;
    public static final int PHYSICAL_KEY_BYTES = 3 * Long.BYTES + Integer.BYTES + 1;
    public static final int MIN_PHYSICAL_PAGE_BYTES = PHYSICAL_KEY_BYTES + Integer.BYTES + 2 * Long.BYTES + Integer.BYTES;
    public static final int PHYSICAL_BRANCH_BYTES = 1 + PHYSICAL_KEY_BYTES + 2 * REFERENCE_BYTES;
    public static final int ROAD_LEAF_BYTES = RoadAssetKeyCodec.BYTES + REFERENCE_BYTES;
    public static final int ROAD_BRANCH_BYTES = RoadAssetKeyCodec.BYTES + 2 * REFERENCE_BYTES;
    public static final int PATH_DESCRIPTOR_BYTES = 2 * Long.BYTES + Integer.BYTES + HASH_BYTES;
    public static final int MAX_PATH_ASSETS = 1 << 18;

    public static final int MAX_PAGE_TRANSFER_BYTES = MAX_PAGE_BYTES + PAGE_DIRECTORY_DEPTH * (1 + PAGE_BRANCH_BYTES) + 1;
    public static final int MAX_PHYSICAL_TRANSFER_BYTES = 1 + Long.SIZE * PHYSICAL_BRANCH_BYTES + MAX_PHYSICAL_PAGE_BYTES;
    public static final int MAX_ROAD_TRANSFER_BYTES = 1 + Long.SIZE * ROAD_BRANCH_BYTES + MAX_ROAD_PAGE_BYTES;
    public static final int MAX_PATH_TRANSFER_BYTES = MAX_PATH_ASSET_BYTES + PATH_DESCRIPTOR_BYTES + Integer.BYTES + 18 * HASH_BYTES;

    private NavigationFormat() {}
}
