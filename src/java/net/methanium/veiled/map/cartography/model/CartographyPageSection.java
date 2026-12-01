package net.methanium.veiled.map.cartography.model;

import java.util.List;
import java.util.Objects;

public sealed interface CartographyPageSection {
    interface PageSource {
        MapPage page(int ordinal);
        long admissionBytes(int first, int count);
    }

    static CartographyPageSection indexed(int count, PageSource source) {
        if (count < 1) throw new IllegalArgumentException("Invalid cartography page count");
        return new Paged(source, 0, count);
    }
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

    final class Paged implements CartographyPageSection {
        private final PageSource source;
        private final int first;
        private final int count;
        private long bytes;

        private Paged(PageSource source, int first, int count) {
            this.source = Objects.requireNonNull(source);
            this.first = first;
            this.count = count;
        }

        @Override public int count() { return count; }
        @Override public synchronized long admissionBytes() {
            if (bytes == 0) bytes = source.admissionBytes(first, count);
            return bytes;
        }

        private Paged left() {
            return new Paged(source, first, count / 2);
        }

        private Paged right() {
            int middle = count / 2;
            return new Paged(source, first + middle, count - middle);
        }
    }

    static CartographyPageSection build(List<MapPage> pages, int from, int to) {
        if (to == from) return null;
        if (to - from == 1) return new Page(pages.get(from));
        int mid = (from + to) >>> 1;
        return new Branch(build(pages, from, mid), build(pages, mid, to));
    }

    static boolean samePages(CartographyPageSection first, CartographyPageSection second) {
        if (sameSource(first, second)) return true;
        if (first == null || second == null || first.count() != second.count()) return false;
        if (first.count() == 1) return first.page(0).equals(second.page(0));
        return samePages(first.left(), second.left()) && samePages(first.right(), second.right());
    }

    static void changedOrdinals(CartographyPageSection before, CartographyPageSection after, int first,
            List<Integer> changed) {
        if (sameSource(before, after)) return;
        if (after.count() == 1) {
            if (before.page(0) != after.page(0)) changed.add(first);
            return;
        }
        var left = after.left();
        changedOrdinals(before.left(), left, first, changed);
        changedOrdinals(before.right(), after.right(), first + left.count(), changed);
    }

    private static boolean sameSource(CartographyPageSection first, CartographyPageSection second) {
        return first == second || first instanceof Paged a && second instanceof Paged b
            && a.source == b.source && a.first == b.first && a.count == b.count;
    }

    private CartographyPageSection left() {
        return switch (this) {
            case Branch branch -> branch.left;
            case Paged paged -> paged.left();
            case Page ignored -> throw new IllegalStateException("Single cartography page has no children");
        };
    }

    private CartographyPageSection right() {
        return switch (this) {
            case Branch branch -> branch.right;
            case Paged paged -> paged.right();
            case Page ignored -> throw new IllegalStateException("Single cartography page has no children");
        };
    }

    default MapPage page(int ordinal) {
        return switch (this) {
            case Page leaf -> leaf.value;
            case Paged paged -> paged.source.page(paged.first + ordinal);
            case Branch branch -> ordinal < branch.left.count()
                ? branch.left.page(ordinal) : branch.right.page(ordinal - branch.left.count());
        };
    }

    default CartographyPageSection replace(int ordinal, MapPage value) {
        if (count() == 1) return value == page(0) ? this : new Page(value);
        var left = left();
        var right = right();
        if (ordinal < left.count()) {
            var next = left.replace(ordinal, value);
            return next == left ? this : new Branch(next, right);
        }

        var next = right.replace(ordinal - left.count(), value);
        return next == right ? this : new Branch(left, next);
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
