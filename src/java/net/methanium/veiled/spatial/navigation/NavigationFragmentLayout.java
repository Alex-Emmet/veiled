package net.methanium.veiled.spatial.navigation;

public final class NavigationFragmentLayout {
    public static final int MAX_DESTINATIONS = 4096;
    public static final int MAX_TABLE_BYTES = 8 << 20;
    /** Leaves room for pieces that deflate can't shrink. */
    public static final int MAX_PIECE_BYTES = (16 << 20) + (1 << 16);

    private NavigationFragmentLayout() {}

    public static long count(long length, int fragmentBytes) {
        if (length <= 0 || fragmentBytes <= 0) throw new IllegalArgumentException("Invalid fragment layout");
        return 1 + (length - 1) / fragmentBytes;
    }

    public static long offset(long length, int fragmentBytes, long index) {
        if (index < 0 || index >= count(length, fragmentBytes))
            throw new IllegalArgumentException("Invalid fragment index");
        return Math.multiplyExact(index, (long) fragmentBytes);
    }

    public static int length(long total, int fragmentBytes, long index) {
        return (int) Math.min(fragmentBytes, total - offset(total, fragmentBytes, index));
    }
}
