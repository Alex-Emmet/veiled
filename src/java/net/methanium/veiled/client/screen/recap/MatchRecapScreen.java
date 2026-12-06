package net.methanium.veiled.client.screen.recap;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.methanium.veiled.client.screen.book.workspace.BookAndLetterScreen;

import java.util.*;
import com.mojang.blaze3d.platform.InputConstants;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.methanium.veiled.client.VeiledScreenInputPolicy;
import net.methanium.veiled.client.recap.*;
import net.methanium.veiled.client.recap.ClientRecapPageSession.ReferenceState;
import net.methanium.veiled.client.recap.RecapVisitGate.Page;
import net.methanium.veiled.client.recap.RecapTooltipViewport.Rect;
import net.methanium.veiled.presentation.recap.BallotMessages;
import net.methanium.veiled.presentation.recap.model.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.*;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

public final class MatchRecapScreen extends Screen implements VeiledScreenInputPolicy, RecapOwnedSurface {
    private static final int HISTORY_ROWS_PER_FRAME = 12;
    private record Line(int y, List<FormattedCharSequence> text, RecapRow row, List<Long> evidence) {}
    private final RecapKey key;
    private final long connectionGeneration = ClientMatchRecapStore.generation();
    private final List<Line> lines = new ArrayList<>();
    private final RecapTooltipPresenter tooltip = new RecapTooltipPresenter();
    private final RecapLinkLayout links = new RecapLinkLayout();
    private final Map<Long, List<Component>> details = new HashMap<>();
    private MatchRecap laidOut;
    private Page layoutPage;
    private RecapLoadState layoutState;
    private RecapTextRenderer text;
    private RecapHistoryLayout historyLayout;
    private int contentHeight;
    private Button previous, next, retry;
    private String language;
    private long resourceGeneration = -1;
    private Long focusedRow;
    private RecapLink focusedLink;
    private int lastMouseX = Integer.MIN_VALUE, lastMouseY = Integer.MIN_VALUE;
    public MatchRecapScreen(RecapKey key) { super(Component.translatable("result.veiled.screen.title")); this.key = key; }
    public RecapKey key() { return key; }
    @Override public RecapKey recapKey() { return key; }
    @Override public long connectionGeneration() { return connectionGeneration; }
    public boolean ownsConnection() { return connectionGeneration == ClientMatchRecapStore.generation() && entry() != null && minecraft.getConnection() != null; }
    private ClientMatchRecapStore.Entry entry() { return ClientMatchRecapStore.get(key); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public Component getNarrationMessage() {
        var e = entry();
        if (e == null || e.recap == null) return getTitle();
        var renderer = new RecapTextRenderer(e.recap, e);
        var narration = Component.empty().append(renderer.message(e.recap.story().title()));
        for (var subtitle : e.recap.story().subtitles()) narration.append("\n").append(renderer.message(subtitle.message()));
        return narration;
    }
    @Override protected void init() {
        previous = addRenderableWidget(Button.builder(Component.translatable("result.veiled.button.summary"), b -> change(Page.SUMMARY))
            .bounds(12, Math.max(0, height - 28), 100, 20).build());
        next = addRenderableWidget(Button.builder(Component.empty(), b -> {
            var e = entry(); if (e == null) return;
            if (e.page == Page.SUMMARY && e.recap != null) change(Page.HISTORY); else onClose();
        }).bounds(Math.max(0, width - 112), Math.max(0, height - 28), 100, 20).build());
        retry = addRenderableWidget(Button.builder(Component.translatable("result.veiled.button.retry"), b -> ClientMatchRecapStore.retry(key))
            .bounds(Math.max(0, width / 2 - 50), Math.max(0, height - 28), 100, 20).build());
        var entry = entry();
        if (entry != null && entry.page == Page.HISTORY) saveAnchor(entry);
        historyLayout = null;
        clearTransient();
        if (entry != null && entry.paged() && entry.page == Page.HISTORY) focusedRow = entry.selectedEvent;
        layoutPage = null;
    }
    private void clearTransient() { tooltip.clear(); links.clear(); details.clear(); focusedRow = null; focusedLink = null; }
    @Override public void removed() { clearTransient(); }
    private boolean locked() { return ClientMatchRecapStore.locked(key); }
    private void change(Page page) {
        var e = entry(); if (e == null || locked()) return;
        if (e.page == Page.HISTORY) saveAnchor(e);
        clearTransient(); e.page = page; layoutPage = null;
    }
    @Override public void onClose() {
        var e = entry(); if (e == null || !allowedInCurrentRoom() || !ClientMatchRecapStore.requestUserClose(key)) return;
        if (e.page == Page.HISTORY) saveAnchor(e);
        if (RoomNavigation.required()) { RoomNavigation.openBook(); }
        else if (e.returnToLetters && minecraft.player != null) minecraft.gui.setScreen(new BookAndLetterScreen<>(minecraft.player.containerMenu, minecraft.player, null, null));
        else minecraft.gui.setScreen(null);
    }
    public boolean handleCloseKey(KeyEvent event) {
        if (event.key() != InputConstants.KEY_ESCAPE && !minecraft.options.keyInventory.matches(event) && !VeiledKeyMappings.matchesBookAndLetter(event)) return false;
        onClose(); return true;
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if (handleCloseKey(event)) return true;
        int code = event.key();
        if (focusedLink != null && (code == InputConstants.KEY_RETURN || code == InputConstants.KEY_SPACE)) { openReference(focusedLink); return true; }
        if (tooltip.focused() && (code == InputConstants.KEY_PAGEUP || code == InputConstants.KEY_PAGEDOWN)) {
            tooltip.scroll(code == InputConstants.KEY_PAGEUP ? 1 : -1, font); return true;
        }
        if (event.isCycleFocus() && (getFocused() == null || focusedLink != null)) {
            var targets = new ArrayList<>(tooltip.links()); targets.addAll(links.links());
            int index = focusedLink == null ? -1 : targets.indexOf(focusedLink);
            int nextIndex = index + (event.hasShiftDown() ? -1 : 1);
            if (nextIndex >= 0 && nextIndex < targets.size()) {
                focusedLink = targets.get(nextIndex);
                minecraft.getNarrator().saySystemNow(text.reference(focusedLink, null)); return true;
            }
            focusedLink = null; focusedRow = null; tooltip.focus(false);
        }
        // Explicit tooltip focus leaves ordinary arrow/button navigation alone.
        if (code == InputConstants.KEY_F6 && entry() != null && entry().page == Page.SUMMARY && !links.links().isEmpty()) {
            setFocused(null); focusedLink = links.links().getFirst();
            minecraft.getNarrator().saySystemNow(text.reference(focusedLink, null)); return true;
        }
        var entry = entry();
        if (code == InputConstants.KEY_F6 && entry != null && entry.page == Page.HISTORY && entry.historyIndex != null) {
            layout();
            int index = entry.historyIndex.nextDetailRow(focusedRow);
            if (entry.paged()) {
                index = focusedRow == null ? 0 : entry.historyIndex.row(focusedRow) + 1;
                while (index < entry.recap.rows().size() && !entry.hasEventDetails(entry.recap.rows().get(index).rowId())) index++;
                if (index == entry.recap.rows().size()) index = -1;
            }
            if (index >= 0) {
                var row = entry.recap.rows().get(index);
                focusedRow = row.rowId();
                entry.selectedEvent = row.rowId();
                focusedLink = null;
                setFocused(null);
                scrollToHistoryRow(entry, index);
                showRow(row, new Rect(24, 18, Math.max(0, width - 48), font.lineHeight), Math.max(0, width - 260), 18);
                tooltip.focus(true);
                minecraft.getNarrator().saySystemNow(tooltip.narration());
            } else {
                focusedRow = null;
                tooltip.clear();
            }
            return true;
        }
        return super.keyPressed(event);
    }
    private Component message(RecapMessage message) { return text.message(message); }
    private void add(Component value, RecapRow row, List<Long> evidence) {
        var wrapped = font.split(value, Math.max(1, width - 48));
        lines.add(new Line(contentHeight, wrapped, row, evidence)); contentHeight += wrapped.size() * (font.lineHeight + 2) + 6;
    }
    private String errorKey(ClientMatchRecapStore.Entry e) {
        if (e.failureReason != null && e.failed()) return "result.veiled.error." + switch (e.failureReason) {
            case EXPIRED -> "expired"; case UNSUPPORTED -> "unsupported"; case UNAUTHORISED -> "unauthorised";
            default -> e.loadState == RecapLoadState.FAILED_RETRYABLE ? "failed_retryable" : "failed_final";
        };
        return "result.veiled.error." + (e.loadState == RecapLoadState.RETRY_WAIT ? "retry_wait" : "preparing");
    }
    private void layout() {
        var e = entry(); if (e == null) return;
        String currentLanguage = minecraft.getLanguageManager().getSelected();
        boolean resourcesChanged = !Objects.equals(language, currentLanguage) || resourceGeneration != ClientMatchRecapStore.resourceGeneration();
        if (resourcesChanged || laidOut != e.recap) {
            language = currentLanguage; resourceGeneration = ClientMatchRecapStore.resourceGeneration();
            if (laidOut == e.recap && e.page == Page.HISTORY) saveAnchor(e);
            historyLayout = null;
            text = e.recap == null ? null : new RecapTextRenderer(e.recap, e);
            Long selected = focusedRow;
            clearTransient();
            if (e.paged() && e.page == Page.HISTORY && selected != null && e.historyIndex != null && e.historyIndex.row(selected) >= 0) {
                focusedRow = selected;
                var row = e.recap.rows().get(e.historyIndex.row(selected));
                showRow(row, new Rect(24, 18, Math.max(0, width - 48), font.lineHeight), Math.max(0, width - 260), 18);
                tooltip.focus(true);
            }
            layoutPage = null;
        }
        if (layoutPage == e.page && laidOut == e.recap && layoutState == e.loadState) return;
        var work = net.methanium.veiled.client.diagnostics.ClientDiagnostics.beginWork();
        layoutPage = e.page; laidOut = e.recap; layoutState = e.loadState; lines.clear(); contentHeight = 0;
        if (e.page == Page.SUMMARY) {
            add(Component.translatable("result.veiled.personal." + e.header.personalResult().name().toLowerCase(Locale.ROOT))
                .withStyle(net.minecraft.ChatFormatting.BOLD, e.header.personalResult() == PersonalResult.WIN ? net.minecraft.ChatFormatting.GREEN
                    : e.header.personalResult() == PersonalResult.LOSS ? net.minecraft.ChatFormatting.RED : net.minecraft.ChatFormatting.WHITE), null, List.of());
            add(Component.translatable("result.veiled.winning." + (e.header.aborted() ? "aborted" : e.header.winningTeam().name().toLowerCase(Locale.ROOT))), null, List.of());
            if (e.recap != null) {
                add(message(e.recap.story().title()).copy().withStyle(net.minecraft.ChatFormatting.BOLD, net.minecraft.ChatFormatting.GOLD), null, List.of());
                for (var subtitle : e.recap.story().subtitles()) add(message(subtitle.message()), null, subtitle.supportingFactIds());
            } else add(Component.translatable(errorKey(e)), null, List.of());
        } else if (e.recap == null) add(Component.translatable(errorKey(e)), null, List.of());
        else if (e.paged() && e.recap.rows().isEmpty()) {
            e.loadHistory();
            add(Component.translatable(e.historyAvailable() ? "result.veiled.history_empty" : "result.veiled.details_pending"),
                null, List.of());
        }
        else {
            if (historyLayout == null) historyLayout = new RecapHistoryLayout(
                e.recap.rows(), text, font, Math.max(1, width - 48), Math.max(0, height - 58));
            if (e.historyIndex != null && e.historyAnchor != null) {
                int anchor = e.historyIndex.row(e.historyAnchor);
                if (anchor >= 0) {
                    historyLayout.wrap(anchor);
                    long start = historyLayout.position(anchor);
                    long lastPixel = historyLayout.position(anchor + 1) - 1;
                    e.historyScroll = Math.min(lastPixel, start + e.historyAnchorOffset);
                }
                else if (e.paged()) e.historyScroll = 0;
            }
        }
        net.methanium.veiled.client.diagnostics.ClientDiagnostics.completeWork(net.methanium.veiled.debug.client.DiagnosticStage.RECAP_LAYOUT,
            work, lines.size(), net.methanium.veiled.client.diagnostics.WorkOutcome.COMPLETED, null, null);
    }

    private List<Line> historyWindow(ClientMatchRecapStore.Entry entry, int viewportHeight) {
        var rows = entry.recap.rows();
        if (rows.isEmpty() || viewportHeight == 0) return List.of();

        var layout = historyLayout;
        entry.historyScroll = Math.clamp(entry.historyScroll, 0, Math.max(0, layout.position(rows.size()) - 1));
        int first = layout.at(entry.historyScroll);
        if (first == rows.size()) return List.of();
        long offset = entry.historyScroll - layout.position(first);
        long started = net.methanium.veiled.client.diagnostics.ClientDiagnostics.start();
        int remaining = HISTORY_ROWS_PER_FRAME;
        var visible = new ArrayList<Line>();
        for (int index = first; index < rows.size(); index++) {
            long position = layout.position(index) - entry.historyScroll;
            if (position >= viewportHeight) break;
            var wrapped = layout.cached(index);
            if (wrapped == null) {
                if (remaining == 0) break;
                wrapped = layout.wrap(index);
                remaining--;
                if (index == first) {
                    offset = Math.min(offset, layout.position(first + 1) - layout.position(first) - 1);
                    entry.historyScroll = layout.position(first) + offset;
                    position = -offset;
                }
            }
            int y = Math.toIntExact(position);
            if (!wrapped.heading().isEmpty()) {
                visible.add(new Line(y, wrapped.heading(), null, List.of()));
                y += layout.lineHeight(wrapped.heading());
            }
            visible.add(new Line(y, wrapped.body(), rows.get(index), List.of()));
        }
        int wrappedRows = HISTORY_ROWS_PER_FRAME - remaining;
        if (wrappedRows > 0) net.methanium.veiled.client.diagnostics.ClientDiagnostics.finish(
            net.methanium.veiled.debug.client.DiagnosticStage.RECAP_LAYOUT, started, wrappedRows);
        saveAnchor(entry);
        return visible;
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        var e = entry(); if (e == null) return;
        layout();
        var work = net.methanium.veiled.client.diagnostics.ClientDiagnostics.beginWork();
        int top = 18, bottom = Math.max(top, height - 40);
        int scroll = e.page == Page.SUMMARY ? e.summaryScroll : 0;
        var currentLines = e.page == Page.HISTORY && historyLayout != null && e.recap != null
            ? historyWindow(e, bottom - top) : lines;
        var clip = new Rect(24, top, Math.max(0, width - 48), bottom - top);
        RecapRow hovered = null; Rect rowRect = null; int visibleRows = 0; links.clear();
        int low = 0, high = currentLines.size();
        while (low < high) { int mid = (low + high) >>> 1; var line = currentLines.get(mid);
            if (line.y() + line.text().size() * (font.lineHeight + 2) < scroll) low = mid + 1; else high = mid; }
        if (clip.width() > 0 && clip.height() > 0) graphics.enableScissor(clip.x(), clip.y(), clip.x() + clip.width(), clip.y() + clip.height());
        for (int index = low; index < currentLines.size(); index++) {
            var line = currentLines.get(index); int y = top + line.y() - scroll; if (y >= bottom) break; visibleRows++;
            var bounds = new Rect(24, Math.max(top, y), Math.max(0, width - 48), Math.max(0, Math.min(bottom, y + line.text().size() * (font.lineHeight + 2)) - Math.max(top, y)));
            if (line.row() != null && bounds.contains(mouseX, mouseY)) { hovered = line.row(); rowRect = bounds; }
            if (clip.width() > 0 && clip.height() > 0) {
                int spacing = font.lineHeight + 2;
                int firstGlyphLine = Math.max(0, Math.floorDiv(top - y - font.lineHeight, spacing) + 1);
                y += firstGlyphLine * spacing;
                for (int glyphLine = firstGlyphLine; glyphLine < line.text().size() && y < bottom; glyphLine++) {
                    var value = line.text().get(glyphLine);
                    int x = e.page == Page.SUMMARY ? (width - font.width(value)) / 2 : 24;
                    graphics.text(font, value, x, y, 0xFFFFFFFF, true);
                    links.line(font, value, x, y, clip, text);
                    y += spacing;
                }
            }
        }
        if (clip.width() > 0 && clip.height() > 0) graphics.disableScissor();
        if (e.recap != null && ownsConnection() && visibleRows > 0)
            net.methanium.veiled.client.onboarding.ClientOnboarding.recapVisible(this);
        links.highlight(graphics, focusedLink == null ? links.at(mouseX, mouseY) : focusedLink);
        previous.visible = e.page == Page.HISTORY; previous.active = !locked();
        retry.visible = e.loadState == RecapLoadState.FAILED_RETRYABLE; retry.active = retry.visible;
        next.active = !locked() && (e.recap != null || e.failed());
        next.setMessage(locked() ? Component.translatable("result.veiled.lock.remaining", (e.gate().remainingNanos(e.page) + 999_999_999L) / 1_000_000_000L)
            : Component.translatable(e.page == Page.SUMMARY && e.recap != null ? "result.veiled.button.next" : "result.veiled.button.done"));
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        net.methanium.veiled.client.diagnostics.ClientDiagnostics.completeWork(e.page == Page.SUMMARY
            ? net.methanium.veiled.debug.client.DiagnosticStage.RECAP_SUMMARY_EXTRACT : net.methanium.veiled.debug.client.DiagnosticStage.RECAP_HISTORY_EXTRACT,
            work, visibleRows, net.methanium.veiled.client.diagnostics.WorkOutcome.COMPLETED, null, null);
        if (mouseX != lastMouseX || mouseY != lastMouseY) { focusedRow = null; focusedLink = null; tooltip.focus(false); lastMouseX = mouseX; lastMouseY = mouseY; }
        if (!tooltip.retains(mouseX, mouseY) && focusedRow == null) {
            var link = links.at(mouseX, mouseY);
            if (link != null) tooltip.show("link:" + link, text.detail(link), new Rect(mouseX, mouseY, 1, 1), mouseX + 4, mouseY + 4);
            else if (hovered != null && (!hovered.details().isEmpty() || hovered.ballot().isPresent() || e.hasEventDetails(hovered.rowId()))) showRow(hovered, rowRect, mouseX + 4, mouseY + 4);
            else tooltip.clear();
        }
        if (text != null) tooltip.draw(graphics, font, width, height, text, focusedLink == null ? tooltip.linkAt(mouseX, mouseY) : focusedLink);
    }
    private void showRow(RecapRow row, Rect bounds, int x, int y) {
        var entry = entry();
        var state = entry == null ? ReferenceState.ABSENT : entry.loadEvent(row.rowId());
        if (state == ReferenceState.LOADING || state == ReferenceState.FAILED) {
            String key = state == ReferenceState.FAILED ? "result.veiled.reference.failed" : "result.veiled.reference.loading";
            tooltip.show("row:" + row.rowId(), List.of(Component.translatable(key)), bounds, x, y);
            return;
        }
        tooltip.show("row:" + row.rowId(), details.computeIfAbsent(row.rowId(), ignored -> {
            var result = new ArrayList<Component>();
            row.ballot().ifPresent(ballot -> ballot.voters().forEach(voter -> result.add(message(BallotMessages.voter(voter)))));
            row.details().forEach(detail -> result.add(message(detail))); return List.copyOf(result);
        }), bounds, x, y);
    }
    private void openReference(RecapLink link) {
        if (text == null || !text.references().permits(link)) return;
        clearTransient(); RoomNavigation.openChild(new RecapReferenceScreen(this, link));
    }
    private void saveAnchor(ClientMatchRecapStore.Entry entry) {
        if (historyLayout == null || laidOut != entry.recap) return;
        int anchor = historyLayout.at(entry.historyScroll);
        if (anchor >= entry.recap.rows().size()) return;

        entry.historyAnchor = entry.recap.rows().get(anchor).rowId();
        entry.historyAnchorOffset = Math.toIntExact(entry.historyScroll - historyLayout.position(anchor));
    }

    private void scrollToHistoryRow(ClientMatchRecapStore.Entry entry, int row) {
        historyLayout.wrap(row);
        moveHistory(entry, historyLayout.position(row));
    }

    private void moveHistory(ClientMatchRecapStore.Entry entry, long position) {
        if (historyLayout == null) return;
        long max = historyLayout.position(entry.recap.rows().size()) - Math.max(0, height - 58);
        entry.historyScroll = Math.clamp(position, 0, Math.max(0, max));
        saveAnchor(entry);
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        var e = entry(); if (e == null) return false;
        if (tooltip.contains(x, y) || tooltip.focused()) { tooltip.scroll(vertical, font); return true; }

        layout();
        int delta = (int) (vertical * 24);
        if (e.page == Page.SUMMARY) {
            if (e.paged() && delta > 0 && e.summaryScroll == 0) e.loadPrevious();
            if (e.paged() && delta < 0 && e.summaryScroll >= contentHeight - Math.max(0, height - 58)) e.loadMore();
            e.summaryScroll = Math.clamp(e.summaryScroll - delta, 0, Math.max(0, contentHeight - Math.max(0, height - 58)));
        } else {
            if (e.paged() && delta > 0 && e.historyScroll == 0) e.loadPrevious();
            if (e.paged() && delta < 0 && historyLayout != null
                    && e.historyScroll >= historyLayout.position(e.recap.rows().size()) - Math.max(0, height - 58)) e.loadMore();
            moveHistory(e, e.historyScroll - delta);
        }
        return true;
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            var link = tooltip.linkAt(event.x(), event.y()); if (link == null && !tooltip.contains(event.x(), event.y())) link = links.at(event.x(), event.y());
            if (link != null) { openReference(link); return true; }
            if (tooltip.contains(event.x(), event.y())) return true;
        }
        var e = entry();
        if (e != null && e.paged() && e.page == Page.HISTORY && event.button() == InputConstants.MOUSE_BUTTON_LEFT
                && event.x() >= 24 && event.x() < width - 24 && event.y() >= 18 && event.y() < height - 40) {
            layout();
            if (historyLayout != null) {
                for (var line : historyWindow(e, height - 58)) {
                    var row = line.row();
                    int y = line.y() + 18;
                    int rowHeight = historyLayout.lineHeight(line.text());
                    if (row == null || event.y() < y || event.y() >= y + rowHeight || !e.hasEventDetails(row.rowId())) continue;
                    e.selectedEvent = row.rowId();
                    focusedRow = row.rowId();
                    if (e.loadEvent(row.rowId()) == ReferenceState.FAILED) e.retryEvent(row.rowId());
                    showRow(row, new Rect(24, y, Math.max(0, width - 48), rowHeight), (int) event.x() + 4, (int) event.y() + 4);
                    tooltip.focus(true);
                    return true;
                }
            }
        }
        if (e != null && e.page == Page.SUMMARY && !locked() && event.button() == InputConstants.MOUSE_BUTTON_LEFT && event.x() >= 24 && event.x() < width - 24 && event.y() >= 18 && event.y() < height - 40) {
            int y = (int) event.y() - 18 + e.summaryScroll;
            for (var line : lines) {
                if (line.evidence().isEmpty() || y < line.y() || y >= line.y() + line.text().size() * (font.lineHeight + 2)) continue;
                int target = e.historyIndex == null ? -1 : e.historyIndex.firstEvidenceRow(line.evidence());
                change(Page.HISTORY);
                if (target < 0 && e.paged()) e.seekEvidence(line.evidence());
                layout();
                if (target >= 0) scrollToHistoryRow(e, target);
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }
}
