package net.methanium.veiled.client.screen.recap;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import net.methanium.veiled.presentation.recap.model.RecapRow;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

final class RecapHistoryLayout {
    private static final int PAGE_SIZE = 256;
    private static final int CACHED_ROWS = 128;

    record WrappedRow(List<FormattedCharSequence> heading, List<FormattedCharSequence> body) {}

    private final List<RecapRow> rows;
    private final RecapTextRenderer text;
    private final Font font;
    private final int width;
    private final int estimate;
    private final int cacheCapacity;
    private final long[][] heightDeltas;
    private final LinkedHashMap<Integer, WrappedRow> cache = new LinkedHashMap<>(16, 0.75F, true);

    RecapHistoryLayout(List<RecapRow> rows, RecapTextRenderer text, Font font, int width, int viewportHeight) {
        this.rows = rows;
        this.text = text;
        this.font = font;
        this.width = width;
        estimate = font.lineHeight + 8;
        cacheCapacity = Math.max(CACHED_ROWS, viewportHeight / 6 + 2);
        heightDeltas = new long[rows.size() / PAGE_SIZE + 1][];
    }

    long position(int row) {
        long height = (long) row * estimate;
        for (int index = row; index > 0; index -= Integer.lowestOneBit(index)) {
            var page = heightDeltas[index / PAGE_SIZE];
            if (page != null) height += page[index % PAGE_SIZE];
        }
        return height;
    }

    int at(long position) {
        int low = 0, high = rows.size();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (position(middle + 1) <= position) low = middle + 1;
            else high = middle;
        }
        return low;
    }

    WrappedRow cached(int index) {
        return cache.get(index);
    }

    WrappedRow wrap(int index) {
        var cached = cache.get(index);
        if (cached != null) return cached;

        var row = rows.get(index);
        var section = row.section();
        List<FormattedCharSequence> heading = List.of();
        if (index == 0 || !rows.get(index - 1).section().equals(section)) {
            heading = font.split(Component.translatable(
                "result.veiled.section." + section.kind().name().toLowerCase(Locale.ROOT), section.round()), width);
        }
        var body = font.split(text.message(row.sentence()), width);
        var wrapped = new WrappedRow(heading, body);
        long height = lineHeight(body) + (heading.isEmpty() ? 0 : lineHeight(heading));
        long delta = height - (position(index + 1) - position(index));
        if (delta != 0) update(index + 1, delta);
        cache.put(index, wrapped);
        if (cache.size() > cacheCapacity) cache.pollFirstEntry();
        return wrapped;
    }

    int lineHeight(List<FormattedCharSequence> lines) {
        return lines.size() * (font.lineHeight + 2) + 6;
    }

    private void update(int index, long delta) {
        while (index <= rows.size()) {
            int page = index / PAGE_SIZE;
            if (heightDeltas[page] == null) heightDeltas[page] = new long[PAGE_SIZE];
            heightDeltas[page][index % PAGE_SIZE] += delta;
            index += Integer.lowestOneBit(index);
        }
    }
}
