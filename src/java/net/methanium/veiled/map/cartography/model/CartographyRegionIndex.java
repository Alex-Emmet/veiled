package net.methanium.veiled.map.cartography.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

final class CartographyRegionIndex {
    private static final Comparator<Candidate> RANK = Comparator
        .comparingInt((Candidate value) -> value.region().priority()).reversed().thenComparing(Candidate::pageId);

    private record Candidate(String pageId, MapWorldRegion region, CartographyRegionBounds bounds) {}

    private record Node(CartographyRegionBounds bounds, Candidate first, String minPage, String maxPage, Node left, Node right) {
        static Node build(Candidate[] candidates, int start, int end) {
            if (end - start == 1) {
                var leaf = candidates[start];
                return new Node(leaf.bounds(), leaf, leaf.pageId(), leaf.pageId(), null, null);
            }

            var bounds = candidates[start].bounds();
            for (int index = start + 1; index < end; index++) {
                bounds = bounds.union(candidates[index].bounds());
            }
            int axis = bounds.longestAxis();
            Arrays.sort(candidates, start, end, Comparator.comparingLong(value -> value.bounds().twiceCenter(axis)));
            int middle = start + (end - start) / 2;
            var left = build(candidates, start, middle);
            var right = build(candidates, middle, end);
            var first = RANK.compare(left.first, right.first) <= 0 ? left.first : right.first;
            var minPage = left.minPage.compareTo(right.minPage) <= 0 ? left.minPage : right.minPage;
            var maxPage = left.maxPage.compareTo(right.maxPage) >= 0 ? left.maxPage : right.maxPage;
            return new Node(bounds, first, minPage, maxPage, left, right);
        }

        Candidate match(double x, double y, double z, String lastPageId, String excluded, Candidate best) {
            if (minPage.equals(excluded) && maxPage.equals(excluded)) return best;
            if (!bounds.contains(x, y, z) || !canImprove(lastPageId, best)) return best;
            if (left == null) return first.region().contains(x, y, z) ? first : best;

            if (RANK.compare(left.first, right.first) <= 0) {
                return right.match(x, y, z, lastPageId, excluded, left.match(x, y, z, lastPageId, excluded, best));
            }
            return left.match(x, y, z, lastPageId, excluded, right.match(x, y, z, lastPageId, excluded, best));
        }

        boolean contains(String pageId, double x, double y, double z) {
            if (!bounds.contains(x, y, z) || pageId.compareTo(minPage) < 0 || pageId.compareTo(maxPage) > 0) return false;
            if (left == null) return first.region().contains(x, y, z);
            return left.contains(pageId, x, y, z) || right.contains(pageId, x, y, z);
        }

        private boolean canImprove(String lastPageId, Candidate best) {
            if (best == null) return true;

            int rank = Integer.compare(first.region().priority(), best.region().priority());
            if (rank != 0) return rank > 0;
            if (best.pageId().equals(lastPageId)) return false;
            if (lastPageId != null && minPage.compareTo(lastPageId) <= 0 && maxPage.compareTo(lastPageId) >= 0) return true;
            return first.pageId().compareTo(best.pageId()) < 0;
        }
    }

    private final Node root;

    CartographyRegionIndex(List<MapPage> pages) {
        var regions = new ArrayList<Candidate>();
        for (var page : pages) {
            for (var region : page.worldRegions()) regions.add(new Candidate(page.id(), region, CartographyRegionBounds.of(region)));
        }
        var candidates = regions.toArray(Candidate[]::new);
        root = candidates.length == 0 ? null : Node.build(candidates, 0, candidates.length);
    }

    String match(String lastPageId, double x, double y, double z, MapPage replacement) {
        String excluded = replacement == null ? null : replacement.id();
        Candidate best = null;
        if (replacement != null) for (var region : replacement.worldRegions()) {
            if ((best == null || region.priority() > best.region().priority()) && region.contains(x, y, z)) {
                best = new Candidate(excluded, region, CartographyRegionBounds.of(region));
            }
        }
        if (root != null) best = root.match(x, y, z, lastPageId, excluded, best);
        return best == null ? null : best.pageId();
    }

    boolean contains(String pageId, double x, double y, double z) {
        return root != null && root.contains(pageId, x, y, z);
    }
}
