package net.methanium.veiled.map.authoring;

import java.util.IdentityHashMap;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.CartographyPageSection;
import net.methanium.veiled.map.cartography.model.MapPage;

final class HistorySizes {
    private static final long ROOT_BYTES = 512;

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

        var section = definition.indexedPages().section();
        return section == null ? ROOT_BYTES : Math.addExact(ROOT_BYTES, section.admissionBytes());
    }

    static final class CartographyHistory {
        private final IdentityHashMap<CartographyDefinition, Integer> roots = new IdentityHashMap<>();
        private final IdentityHashMap<CartographyPageSection, Integer> sections = new IdentityHashMap<>();
        private final IdentityHashMap<MapPage, PageRetention> pages = new IdentityHashMap<>();
        private long bytes;

        long bytes() {
            return bytes;
        }

        CartographyLease retain(CartographyDefinition definition) {
            if (definition == null) return new CartographyLease(null);
            Integer references = roots.get(definition);
            if (references == null) {
                var section = definition.indexedPages().section();
                Math.addExact(bytes, cartography(definition));
                retainSection(section);
                bytes += ROOT_BYTES;
            }
            roots.put(definition, references == null ? 1 : references + 1);
            return new CartographyLease(definition);
        }

        private void retainSection(CartographyPageSection section) {
            if (section == null || sections.merge(section, 1, Math::addExact) > 1) return;
            switch (section) {
                case CartographyPageSection.Branch branch -> {
                    retainSection(branch.left());
                    retainSection(branch.right());
                }
                case CartographyPageSection.Paged paged -> bytes += paged.admissionBytes();
                case CartographyPageSection.Page leaf -> {
                    var retention = pages.computeIfAbsent(leaf.value(), page -> {
                        long weight = leaf.admissionBytes();
                        bytes += weight;
                        return new PageRetention(weight);
                    });
                    retention.roots++;
                }
            }
        }

        private void releaseSection(CartographyPageSection section) {
            if (section == null) return;
            int sectionReferences = sections.get(section);
            if (sectionReferences > 1) {
                sections.put(section, sectionReferences - 1);
                return;
            }
            sections.remove(section);
            switch (section) {
                case CartographyPageSection.Branch branch -> {
                    releaseSection(branch.left());
                    releaseSection(branch.right());
                }
                case CartographyPageSection.Paged paged -> bytes -= paged.admissionBytes();
                case CartographyPageSection.Page leaf -> {
                    var page = leaf.value();
                    var retention = pages.get(page);
                    if (--retention.roots == 0) {
                        pages.remove(page);
                        bytes -= retention.bytes;
                    }
                }
            }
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
                    releaseSection(definition.indexedPages().section());
                } else {
                    roots.put(definition, references - 1);
                }
                definition = null;
            }
        }
    }
}
