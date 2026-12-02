package net.methanium.veiled.client.cartography;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec.Overlays;

final class LiveViewportOverlays {
    private static final int LABEL_CACHE_ROWS = 4096;
    private static final int HOTSPOT_CACHE_ROWS = 1024;
    private record RankedLabel(long ordinal, MapElement.Label label) {}
    private static final Comparator<RankedLabel> LABEL_ORDER =
        Comparator.<RankedLabel>comparingInt(row -> row.label().style().priority()).reversed()
            .thenComparingLong(RankedLabel::ordinal);

    private final PriorityQueue<RankedLabel> labels = new PriorityQueue<>(LABEL_ORDER.reversed());
    private final ArrayList<MapHotspot> hotspots = new ArrayList<>();
    private long ordinal;
    private boolean omittedHotspots;

    boolean accept(Overlays window, Predicate<MapElement.Label> labelVisible, Consumer<MapHotspot> drawHotspot) {
        boolean changed = false;
        for (var element : window.labels()) {
            var label = (MapElement.Label) element;
            if (!labelVisible.test(label)) continue;
            var candidate = new RankedLabel(ordinal++, label);
            if (labels.size() == LABEL_CACHE_ROWS) {
                if (LABEL_ORDER.compare(candidate, labels.element()) >= 0) continue;
                labels.remove();
            }
            labels.add(candidate);
            changed = true;
        }
        int retained = Math.min(window.hotspots().size(), HOTSPOT_CACHE_ROWS - hotspots.size());
        omittedHotspots |= retained < window.hotspots().size();
        hotspots.addAll(window.hotspots().subList(0, retained));
        window.hotspots().forEach(drawHotspot);
        return changed;
    }

    List<MapElement> labels() {
        return labels.stream().sorted(Comparator.comparingLong(RankedLabel::ordinal))
            .<MapElement>map(RankedLabel::label).toList();
    }

    List<MapHotspot> hotspots() { return hotspots; }

    boolean omittedHotspots() { return omittedHotspots; }

    void clear() {
        labels.clear();
        hotspots.clear();
        ordinal = 0;
        omittedHotspots = false;
    }
}
