package net.methanium.veiled.map.cartography.model;

public record CartographyWeight(long encodedBytes, long rows, long vertices) {
    public static final int MAX_ROW_BYTES = 16 * 1024;
    public static final CartographyWeight ZERO = new CartographyWeight(0, 0, 0);

    public CartographyWeight {
        if (encodedBytes < 0 || rows < 0 || vertices < 0) {
            throw new IllegalArgumentException("Negative cartography weight");
        }
    }

    public CartographyWeight plus(CartographyWeight other) {
        return new CartographyWeight(Math.addExact(encodedBytes, other.encodedBytes),
            Math.addExact(rows, other.rows), Math.addExact(vertices, other.vertices));
    }

    public long admissionBytes() {
        // Admission units conservatively charge encoded data, row overhead and vertex work, not measured heap size.
        return Math.addExact(encodedBytes, Math.addExact(Math.multiplyExact(rows, 512L), Math.multiplyExact(vertices, 64L)));
    }
}
