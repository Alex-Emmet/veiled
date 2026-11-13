package net.methanium.veiled.client.screen;

import java.util.*;
import com.mojang.blaze3d.platform.InputConstants;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.methanium.veiled.client.VeiledScreenInputPolicy;
import net.methanium.veiled.client.recap.*;
import net.methanium.veiled.client.recap.RecapVisitGate.Page;
import net.methanium.veiled.client.recap.RecapTooltipViewport.Rect;
import net.methanium.veiled.recap.BallotMessages;
import net.methanium.veiled.recap.model.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.*;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

public final class MatchRecapScreen extends Screen implements VeiledScreenInputPolicy, RecapOwnedSurface {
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
        var renderer = new RecapTextRenderer(e.recap);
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
        clearTransient(); layoutPage = null;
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
        if (RoomNavigation.required()) { RoomNavigation.root().showBook(); RoomNavigation.openRoot(); }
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
        if (code == InputConstants.KEY_F6 && entry() != null && entry().page == Page.HISTORY) {
            var rows = lines.stream().filter(line -> line.row() != null && (!line.row().details().isEmpty() || line.row().ballot().isPresent())).toList();
            int index = -1;
            for (int i = 0; i < rows.size(); i++) if (Objects.equals(focusedRow, rows.get(i).row().rowId())) index = i;
            if (index + 1 < rows.size()) {
                var line = rows.get(index + 1); focusedRow = line.row().rowId(); focusedLink = null; setFocused(null);
                entry().historyScroll = Math.clamp(line.y(), 0, Math.max(0, contentHeight - Math.max(0, height - 58)));
                saveAnchor(entry());
                showRow(line.row(), new Rect(24, 18, Math.max(0, width - 48), font.lineHeight), Math.max(0, width - 260), 18);
                tooltip.focus(true); minecraft.getNarrator().saySystemNow(tooltip.narration());
            } else { focusedRow = null; tooltip.clear(); }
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
            text = e.recap == null ? null : new RecapTextRenderer(e.recap); clearTransient(); layoutPage = null;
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
        else {
            RecapSectionId section = null;
            for (var row : e.recap.rows()) {
                if (!row.section().equals(section)) {
                    section = row.section();
                    add(Component.translatable("result.veiled.section." + section.kind().name().toLowerCase(Locale.ROOT), section.round()), null, List.of());
                }
                add(message(row.sentence()), row, List.of());
            }
            if (e.historyAnchor != null) for (var line : lines) if (line.row() != null && line.row().rowId() == e.historyAnchor) {
                e.historyScroll = Math.clamp(line.y() + e.historyAnchorOffset, 0, Math.max(0, contentHeight - Math.max(0, height - 58))); break;
            }
        }
        net.methanium.veiled.client.diagnostics.ClientDiagnostics.completeWork(net.methanium.veiled.debug.client.DiagnosticStage.RECAP_LAYOUT,
            work, lines.size(), net.methanium.veiled.client.diagnostics.WorkOutcome.COMPLETED, null, null);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        var e = entry(); if (e == null) return;
        layout();
        var work = net.methanium.veiled.client.diagnostics.ClientDiagnostics.beginWork();
        if (e.automaticVisit && !e.soundPlayed && e.revealStarted != 0) {
            e.soundPlayed = true;
            var sound = switch (e.header.personalResult()) {
                case WIN -> net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.PLAYER_LEVELUP, 1.0F);
                case LOSS -> net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.VILLAGER_NO, 1.0F);
                default -> net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F);
            };
            minecraft.getSoundManager().play(sound);
        }
        int scroll = e.page == Page.SUMMARY ? e.summaryScroll : e.historyScroll, top = 18, bottom = Math.max(top, height - 40);
        var clip = new Rect(24, top, Math.max(0, width - 48), bottom - top);
        RecapRow hovered = null; Rect rowRect = null; int visibleRows = 0; links.clear();
        int low = 0, high = lines.size();
        while (low < high) { int mid = (low + high) >>> 1; var line = lines.get(mid);
            if (line.y() + line.text().size() * (font.lineHeight + 2) < scroll) low = mid + 1; else high = mid; }
        if (clip.width() > 0 && clip.height() > 0) graphics.enableScissor(clip.x(), clip.y(), clip.x() + clip.width(), clip.y() + clip.height());
        for (int index = low; index < lines.size(); index++) {
            var line = lines.get(index); int y = top + line.y() - scroll; if (y >= bottom) break; visibleRows++;
            var bounds = new Rect(24, Math.max(top, y), Math.max(0, width - 48), Math.max(0, Math.min(bottom, y + line.text().size() * (font.lineHeight + 2)) - Math.max(top, y)));
            if (line.row() != null && bounds.contains(mouseX, mouseY)) { hovered = line.row(); rowRect = bounds; }
            boolean revealed = e.page != Page.SUMMARY || index < 2 || !e.automaticVisit || ClientMatchRecapStore.settings().reducedMotion()
                || e.recap == null || e.revealStarted != 0 && System.nanoTime() - e.revealStarted >= (index == 2 ? 400_000_000L : Math.min(2_000_000_000L, 900_000_000L + (index - 3L) * 180_000_000L));
            for (var value : line.text()) {
                if (revealed && y + font.lineHeight > top && y < bottom && clip.width() > 0 && clip.height() > 0) {
                    graphics.text(font, value, 24, y, 0xFFFFFFFF, true); links.line(font, value, 24, y, clip, text);
                }
                y += font.lineHeight + 2;
            }
        }
        if (clip.width() > 0 && clip.height() > 0) graphics.disableScissor();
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
            else if (hovered != null && (!hovered.details().isEmpty() || hovered.ballot().isPresent())) showRow(hovered, rowRect, mouseX + 4, mouseY + 4);
            else tooltip.clear();
        }
        if (text != null) tooltip.draw(graphics, font, width, height, text, focusedLink == null ? tooltip.linkAt(mouseX, mouseY) : focusedLink);
    }
    private void showRow(RecapRow row, Rect bounds, int x, int y) {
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
    private void saveAnchor(ClientMatchRecapStore.Entry e) {
        Line anchor = null;
        for (var line : lines) { if (line.y() > e.historyScroll) break; if (line.row() != null) anchor = line; }
        if (anchor == null) { e.historyAnchor = null; e.historyAnchorOffset = 0; }
        else { e.historyAnchor = anchor.row().rowId(); e.historyAnchorOffset = e.historyScroll - anchor.y(); }
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        var e = entry(); if (e == null) return false;
        if (tooltip.contains(x, y) || tooltip.focused()) { tooltip.scroll(vertical, font); return true; }
        int old = e.page == Page.SUMMARY ? e.summaryScroll : e.historyScroll;
        int value = Math.clamp(old - (int) (vertical * 24), 0, Math.max(0, contentHeight - Math.max(0, height - 58)));
        if (e.page == Page.SUMMARY) e.summaryScroll = value; else { e.historyScroll = value; saveAnchor(e); }
        return true;
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0) {
            var link = tooltip.linkAt(event.x(), event.y()); if (link == null && !tooltip.contains(event.x(), event.y())) link = links.at(event.x(), event.y());
            if (link != null) { openReference(link); return true; }
            if (tooltip.contains(event.x(), event.y())) return true;
        }
        var e = entry();
        if (e != null && e.page == Page.SUMMARY && !locked() && event.button() == 0 && event.x() >= 24 && event.x() < width - 24 && event.y() >= 18 && event.y() < height - 40) {
            int y = (int) event.y() - 18 + e.summaryScroll;
            for (var line : lines) {
                if (line.evidence().isEmpty() || y < line.y() || y >= line.y() + line.text().size() * (font.lineHeight + 2)) continue;
                var evidence = line.evidence(); change(Page.HISTORY); layout();
                for (var target : lines) if (target.row() != null && target.row().supportingFactIds().stream().anyMatch(evidence::contains)) {
                    e.historyScroll = Math.min(target.y(), Math.max(0, contentHeight - Math.max(0, height - 58))); break;
                }
                saveAnchor(e); return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }
}
