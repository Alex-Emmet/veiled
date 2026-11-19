package net.methanium.veiled.client.screen.recap;

import java.util.*;
import net.methanium.veiled.client.recap.RecapTooltipViewport;
import net.methanium.veiled.client.recap.RecapTooltipViewport.Rect;
import net.minecraft.client.gui.*;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** One bounded tooltip for ballots, row details and historical references. */
final class RecapTooltipPresenter {
    private String identity;
    private List<Component> paragraphs = List.of();
    private List<FormattedCharSequence> wrapped = List.of();
    private Rect frame = new Rect(0, 0, 0, 0), anchor = frame;
    private int bridgeX, bridgeY;
    private final RecapLinkLayout links = new RecapLinkLayout();
    private int scroll, layoutWidth = -1;
    private boolean keyboardFocus;
    void clear() { identity = null; paragraphs = List.of(); wrapped = List.of(); frame = new Rect(0, 0, 0, 0); links.clear(); scroll = 0; layoutWidth = -1; keyboardFocus = false; }
    boolean visible() { return identity != null; }
    boolean focused() { return keyboardFocus; }
    void focus(boolean value) { keyboardFocus = value; }
    boolean contains(double x, double y) { return visible() && frame.contains(x, y); }
    boolean retains(double x, double y) {
        if (!visible()) return false;
        if (keyboardFocus || contains(x, y) || anchor.contains(x, y)) return true;
        // Only the narrow bridge from the trigger point to its adjoining tooltip edge.
        int edgeX = Math.clamp(bridgeX, frame.x(), frame.x() + frame.width());
        int edgeY = Math.clamp(bridgeY, frame.y(), frame.y() + frame.height());
        double dx = edgeX - bridgeX, dy = edgeY - bridgeY;
        double distance = dx * dx + dy * dy;
        double t = distance == 0 ? 0 : Math.clamp(((x - bridgeX) * dx + (y - bridgeY) * dy) / distance, 0, 1);
        double offsetX = x - bridgeX - t * dx, offsetY = y - bridgeY - t * dy;
        return offsetX * offsetX + offsetY * offsetY <= 16;
    }
    void show(String id, List<Component> content, Rect trigger, int x, int y) {
        if (!Objects.equals(identity, id)) {
            clear(); identity = id; paragraphs = List.copyOf(content); frame = new Rect(x, y, 0, 0);
            bridgeX = Math.clamp(x - 4, trigger.x(), trigger.x() + trigger.width());
            bridgeY = Math.clamp(y - 4, trigger.y(), trigger.y() + trigger.height());
        }
        anchor = trigger;
    }
    Component narration() { var result = Component.empty(); for (var paragraph : paragraphs) result.append(paragraph).append("\n"); return result; }
    RecapLink linkAt(double x, double y) { return contains(x, y) ? links.at(x, y) : null; }
    List<RecapLink> links() { return links.links(); }
    void scroll(double vertical, Font font) {
        scroll = (int) RecapTooltipViewport.clampScroll(scroll - (long) (vertical * 24), (long) wrapped.size() * (font.lineHeight + 2), Math.max(0, frame.height() - 12));
    }
    void draw(GuiGraphicsExtractor graphics, Font font, int width, int height, RecapTextRenderer renderer, RecapLink highlighted) {
        if (!visible() || width <= 0 || height <= 0) return;
        var work = net.methanium.veiled.client.diagnostics.ClientDiagnostics.beginWork();
        int outerWidth = Math.min(260, width), innerWidth = Math.max(1, outerWidth - 12);
        if (layoutWidth != innerWidth) {
            var lines = new ArrayList<FormattedCharSequence>();
            for (var paragraph : paragraphs) lines.addAll(font.split(paragraph, innerWidth));
            wrapped = List.copyOf(lines); layoutWidth = innerWidth;
            net.methanium.veiled.client.recap.RecapDiagnostics.record(net.methanium.veiled.client.recap.RecapDiagnostics.Event.TOOLTIP_LAYOUT,
                net.methanium.veiled.client.recap.RecapDiagnostics.Reason.REBUILT, wrapped.size());
        }
        long contentHeight = (long) wrapped.size() * (font.lineHeight + 2);
        frame = RecapTooltipViewport.fit(width, height, outerWidth, contentHeight + 12, frame.x(), frame.y());
        scroll = (int) RecapTooltipViewport.clampScroll(scroll, contentHeight, Math.max(0, frame.height() - 12));
        graphics.fill(frame.x(), frame.y(), frame.x() + frame.width(), frame.y() + frame.height(), 0xF0101020);
        links.clear();
        if (frame.width() > 12 && frame.height() > 12) {
            var clip = new Rect(frame.x() + 6, frame.y() + 6, frame.width() - 12, frame.height() - 12);
            graphics.enableScissor(clip.x(), clip.y(), clip.x() + clip.width(), clip.y() + clip.height());
            int y = clip.y() - scroll;
            for (var line : wrapped) {
                if (y + font.lineHeight > clip.y() && y < clip.y() + clip.height()) {
                    graphics.text(font, line, clip.x(), y, 0xFFFFFFFF, true);
                    links.line(font, line, clip.x(), y, clip, renderer);
                }
                y += font.lineHeight + 2;
            }
            graphics.disableScissor();
            links.highlight(graphics, highlighted);
        }
        net.methanium.veiled.client.diagnostics.ClientDiagnostics.completeWork(net.methanium.veiled.debug.client.DiagnosticStage.RECAP_BALLOT_TOOLTIP,
            work, wrapped.size(), net.methanium.veiled.client.diagnostics.WorkOutcome.COMPLETED, null, null);
    }
}
