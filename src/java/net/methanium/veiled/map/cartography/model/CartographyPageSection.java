package net.methanium.veiled.map.cartography.model;

import java.util.List;

public sealed interface CartographyPageSection {
    int count();
    long admissionBytes();

    final class Page implements CartographyPageSection {
        private final MapPage value;
        private long bytes;

        private Page(MapPage value) {
            this.value = java.util.Objects.requireNonNull(value);
        }

        public MapPage value() { return value; }
        @Override public int count() { return 1; }
        @Override public synchronized long admissionBytes() {
            if (bytes == 0) bytes = weight(value);
            return bytes;
        }
    }

    final class Branch implements CartographyPageSection {
        private final CartographyPageSection left, right;
        private final int count;
        private long bytes;

        private Branch(CartographyPageSection left, CartographyPageSection right) {
            this.left = left;
            this.right = right;
            count = Math.addExact(left.count(), right.count());
        }

        public CartographyPageSection left() { return left; }
        public CartographyPageSection right() { return right; }
        @Override public int count() { return count; }
        @Override public synchronized long admissionBytes() {
            if (bytes == 0) bytes = Math.addExact(left.admissionBytes(), right.admissionBytes());
            return bytes;
        }
    }

    static CartographyPageSection build(List<MapPage> pages, int from, int to) {
        if (to == from) return null;
        if (to - from == 1) return new Page(pages.get(from));
        int mid = (from + to) >>> 1;
        return new Branch(build(pages, from, mid), build(pages, mid, to));
    }

    static boolean samePages(CartographyPageSection first, CartographyPageSection second) {
        if (first == second) return true;
        if (first == null || second == null || first.count() != second.count()) return false;
        return switch (first) {
            case Page page -> page.value.equals(((Page) second).value);
            case Branch branch -> {
                var other = (Branch) second;
                yield samePages(branch.left, other.left) && samePages(branch.right, other.right);
            }
        };
    }

    default MapPage page(int ordinal) {
        return switch (this) {
            case Page leaf -> leaf.value;
            case Branch branch -> ordinal < branch.left.count()
                ? branch.left.page(ordinal) : branch.right.page(ordinal - branch.left.count());
        };
    }

    default CartographyPageSection replace(int ordinal, MapPage value) {
        return switch (this) {
            case Page leaf -> value == leaf.value ? this : new Page(value);
            case Branch branch -> {
                var left = branch.left;
                var right = branch.right;
                if (ordinal < left.count()) {
                    var next = left.replace(ordinal, value);
                    yield next == left ? this : new Branch(next, right);
                }
                var next = right.replace(ordinal - left.count(), value);
                yield next == right ? this : new Branch(left, next);
            }
        };
    }

    private static long weight(MapPage page) {
        var pixels = page.drawing().pixels();
        long bytes = 1024L + page.displayName().length() * 2L + pixels.tiles().size() * 96L;
        bytes = Math.addExact(bytes, pixels.encodedBytes());
        bytes = Math.addExact(bytes, CartographyRows.freeze(page.drawing().elements()).accountingWeight().admissionBytes());
        bytes = Math.addExact(bytes, CartographyRows.freeze(page.hotspots()).accountingWeight().admissionBytes());
        return Math.addExact(bytes, CartographyRows.freeze(page.worldRegions()).accountingWeight().admissionBytes());
    }
}
