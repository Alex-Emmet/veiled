package net.methanium.veiled.map.authoring;

import java.util.IdentityHashMap;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapPage;

final class HistorySizes {
    private HistorySizes() {}

    static long fullState(MapDraftState state) {
        return Math.addExact(draft(state), cartography(state.cartography()));
    }

    static long draft(MapDraftState state) {
        long bytes = 2048L
            + state.displayName().length() * 2L
            + state.playerSlots().size() * 512L
            + state.executionPositions().size() * 256L;

        for (var location : state.spatial().locations()) {
            bytes += 256L + (location.id().length() + location.labelKey().length()) * 2L;
        }
        for (var volume : state.spatial().triggerVolumes()) bytes += 128L + volume.id().length() * 2L;
        if (state.panorama() != null) bytes += 48L + state.panorama().contentDigest().length() * 2L;
        long pathBytes = Math.addExact(Math.multiplyExact(state.paths().points().size(), 96L),
            Math.multiplyExact(state.paths().links().size(), 96L));
        for (var binding : state.paths().destinationBindings()) {
            pathBytes = Math.addExact(pathBytes, Math.addExact(96L, Math.multiplyExact(binding.pointIds().size(), 32L)));
        }
        return Math.addExact(bytes, pathBytes);
    }

    static long cartography(CartographyDefinition definition) {
        if (definition == null) {
            return 0L;
        }

        long bytes = 512L;

        for (MapPage page : definition.pages()) bytes = Math.addExact(bytes, page(page));
        return bytes;
    }

    private static long page(MapPage page) {
        var pixels = page.drawing().pixels();
        long bytes = 1024L
            + page.displayName().length() * 2L
            + page.worldRegions().size() * 512L
            + pixels.tiles().size() * 96L
            + pixels.encodedBytes();

        for (MapElement element : page.drawing().elements()) {
            if (element instanceof MapElement.Label label) {
                bytes += 256L + label.text().length() * 2L;
            }
        }

        for (MapHotspot hotspot : page.hotspots()) {
            bytes += 512L
                + hotspot.label().length() * 2L
                + hotspot.polygon().size() * 64L;
        }

        return bytes;
    }

    static final class CartographyHistory {
        private static final long ROOT_BYTES = 512;

        private final IdentityHashMap<CartographyDefinition, Integer> roots = new IdentityHashMap<>();
        private final IdentityHashMap<MapPage, PageRetention> pages = new IdentityHashMap<>();
        private long bytes;

        long bytes() {
            return bytes;
        }

        CartographyLease retain(CartographyDefinition definition) {
            if (definition == null) return new CartographyLease(null);
            Integer references = roots.get(definition);
            if (references == null) {
                var newPages = new IdentityHashMap<MapPage, PageRetention>();
                for (MapPage page : definition.pages()) {
                    if (!pages.containsKey(page)) newPages.computeIfAbsent(page, value -> new PageRetention(page(value)));
                }
                newPages.forEach((page, retention) -> {
                    bytes += retention.bytes;
                    pages.put(page, retention);
                });
                for (MapPage page : definition.pages()) pages.get(page).roots++;
                bytes += ROOT_BYTES;
            }
            roots.put(definition, references == null ? 1 : references + 1);
            return new CartographyLease(definition);
        }

        private static final class PageRetention {
            private final long bytes;
            private int roots;

            PageRetention(long bytes) {
                this.bytes = bytes;
            }
        }

        final class CartographyLease implements AutoCloseable {
            private CartographyDefinition definition;

            private CartographyLease(CartographyDefinition definition) {
                this.definition = definition;
            }

            CartographyDefinition definition() {
                return definition;
            }

            @Override public void close() {
                if (definition == null) return;
                int references = roots.get(definition);
                if (references == 1) {
                    roots.remove(definition);
                    bytes -= ROOT_BYTES;
                    for (MapPage page : definition.pages()) {
                        PageRetention retention = pages.get(page);
                        if (--retention.roots == 0) {
                            pages.remove(page);
                            bytes -= retention.bytes;
                        }
                    }
                } else {
                    roots.put(definition, references - 1);
                }
                definition = null;
            }
        }
    }
}
