package net.methanium.veiled.client.screen.recap;

import java.util.*;
import net.minecraft.client.gui.Font;
import net.minecraft.util.FormattedCharSequence;
import net.methanium.veiled.client.recap.RecapTooltipViewport.Rect;

/** Drawing and interaction use the same wrapped glyph sequences and clipping bounds. */
final class RecapLinkLayout {
    record Hit(Rect rect, RecapLink link) {}
    private final List<Hit> hits = new ArrayList<>();
    void clear() { hits.clear(); }
    void highlight(net.minecraft.client.gui.GuiGraphicsExtractor graphics, RecapLink link) {
        if (link == null) return;
        for (var hit : hits) if (hit.link().equals(link)) {
            var rect = hit.rect(); graphics.fill(rect.x(), rect.y(), rect.x() + rect.width(), rect.y() + rect.height(), 0x445F7FAF);
        }
    }
    List<RecapLink> links() { return hits.stream().map(Hit::link).distinct().toList(); }
    RecapLink at(double x, double y) { return hits.stream().filter(hit -> hit.rect().contains(x, y)).map(Hit::link).findFirst().orElse(null); }
    void line(Font font, FormattedCharSequence text, int x, int y, Rect clip, RecapTextRenderer renderer) {
        if (renderer == null) {
            return;
        }

        int[] cursor = {x};
        text.accept((index, style, codePoint) -> {
            int advance = font.width(FormattedCharSequence.codepoint(codePoint, style));
            var link = renderer.resolve(style.getInsertion());
            int left = Math.max(cursor[0], clip.x()), right = Math.min(cursor[0] + advance, clip.x() + clip.width());
            int top = Math.max(y, clip.y()), bottom = Math.min(y + font.lineHeight, clip.y() + clip.height());
            if (link != null && right > left && bottom > top) {
                var rect = new Rect(left, top, right - left, bottom - top);
                var prior = hits.isEmpty() ? null : hits.getLast();
                if (prior != null && prior.link().equals(link) && prior.rect().y() == top && prior.rect().x() + prior.rect().width() == left) {
                    hits.set(hits.size() - 1, new Hit(new Rect(prior.rect().x(), top, right - prior.rect().x(), bottom - top), link));
                } else hits.add(new Hit(rect, link));
            }
            cursor[0] += advance; return true;
        });
    }
}
