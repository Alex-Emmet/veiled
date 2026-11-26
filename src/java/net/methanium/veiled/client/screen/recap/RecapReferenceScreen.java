package net.methanium.veiled.client.screen.recap;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;


import com.mojang.blaze3d.platform.InputConstants;

import java.util.*;
import net.methanium.veiled.client.recap.ClientMatchRecapStore;
import net.methanium.veiled.client.recap.ClientRecapPageSession.ReferenceState;
import net.methanium.veiled.network.recap.RecapArchiveSection;
import net.methanium.veiled.client.recap.RecapTooltipViewport.Rect;
import net.methanium.veiled.presentation.recap.model.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.*;
import net.minecraft.network.chat.Component;

/** A historical reference is a child, never a third primary recap page. */
public final class RecapReferenceScreen extends Screen implements RecapOwnedSurface, net.methanium.veiled.client.VeiledScreenInputPolicy {
    private final Screen parent;
    private final RecapKey key;
    private final long generation;
    private final RecapLink target;
    private final RecapLinkLayout links = new RecapLinkLayout();
    private final RecapTooltipPresenter tooltip = new RecapTooltipPresenter();
    private MatchRecap document;
    private RecapTextRenderer text;
    private List<net.minecraft.util.FormattedCharSequence> lines = List.of();
    private int scroll;
    private String language;
    private long resources;
    private RecapLink focusedLink;
    private Button retry;
    public RecapReferenceScreen(Screen parent, RecapLink target) {
        super(Component.translatable("result.veiled.screen.title")); this.parent = parent; this.target = target;
        var owner = (RecapOwnedSurface) parent; key = owner.recapKey(); generation = owner.connectionGeneration();
    }
    @Override public RecapKey recapKey() { return key; }
    @Override public long connectionGeneration() { return generation; }
    @Override public boolean isPauseScreen() { return false; }
    @Override protected void init() {
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), b -> onClose()).bounds(12, Math.max(0, height - 28), 100, 20).build());
        retry = addRenderableWidget(Button.builder(Component.translatable("result.veiled.button.retry"), button -> {
            var entry = ClientMatchRecapStore.get(key);
            if (entry == null) return;
            if (target instanceof RecapLink.Role role) entry.retryReference(RecapArchiveSection.ROLES, role.roleId());
            else entry.retryReference(RecapArchiveSection.GLOSSARY, RecapTextRenderer.term(target).id());
            document = null;
        }).bounds(Math.max(12, width - 112), Math.max(0, height - 28), 100, 20).build());
        retry.visible = false;
        document = null; tooltip.clear(); links.clear(); focusedLink = null;
    }
    @Override public void onClose() { RoomNavigation.back(parent); }
    @Override public void removed() { tooltip.clear(); links.clear(); focusedLink = null; }
    private void open(RecapLink link) { tooltip.clear(); RoomNavigation.openChild(new RecapReferenceScreen(this, link)); }
    @Override public boolean keyPressed(KeyEvent event) {
        if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE || minecraft.options.keyInventory.matches(event)
                || net.methanium.veiled.client.VeiledKeyMappings.matchesBookAndLetter(event)) { onClose(); return true; }
        if (focusedLink != null && (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_RETURN || event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_SPACE)) { open(focusedLink); return true; }
        if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_F6 && !links.links().isEmpty()) {
            setFocused(null); focusedLink = links.links().getFirst(); minecraft.getNarrator().saySystemNow(text.reference(focusedLink, null)); return true;
        }
        if (event.isCycleFocus() && getFocused() == null) {
            var targets = links.links(); int index = focusedLink == null ? -1 : targets.indexOf(focusedLink);
            int next = index + (event.hasShiftDown() ? -1 : 1);
            if (next >= 0 && next < targets.size()) { focusedLink = targets.get(next); minecraft.getNarrator().saySystemNow(text.reference(focusedLink, null)); return true; }
            focusedLink = null;
        }
        return super.keyPressed(event);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        var e = ClientMatchRecapStore.get(key);
        if (e == null || e.recap == null || !allowedInCurrentRoom()) return;
        String selected = minecraft.getLanguageManager().getSelected();
        if (document != e.recap || !Objects.equals(language, selected) || resources != ClientMatchRecapStore.resourceGeneration()) {
            document = e.recap; language = selected; resources = ClientMatchRecapStore.resourceGeneration();
            text = new RecapTextRenderer(document, e); tooltip.clear(); links.clear(); focusedLink = null;
            retry.visible = text.references().state(target) == ReferenceState.FAILED;
            var wrapped = new ArrayList<net.minecraft.util.FormattedCharSequence>();
            for (var paragraph : text.detail(target)) { wrapped.addAll(font.split(paragraph, Math.max(1, width - 48))); wrapped.add(net.minecraft.util.FormattedCharSequence.EMPTY); }
            wrapped.addAll(font.split(Component.translatable("result.veiled.reference.historical"), Math.max(1, width - 48)));
            for (var setting : new TreeMap<>(text.references().capturedSettings()).entrySet())
                wrapped.addAll(font.split(Component.literal(setting.getKey() + ": " + setting.getValue()), Math.max(1, width - 48)));
            lines = List.copyOf(wrapped);
        }
        var clip = new Rect(24, 18, Math.max(0, width - 48), Math.max(0, height - 58));
        scroll = Math.clamp(scroll, 0, Math.max(0, lines.size() * (font.lineHeight + 2) - clip.height())); links.clear();
        if (clip.width() > 0 && clip.height() > 0) {
            graphics.enableScissor(clip.x(), clip.y(), clip.x() + clip.width(), clip.y() + clip.height());
            int y = clip.y() - scroll;
            for (var line : lines) {
                if (y + font.lineHeight > clip.y() && y < clip.y() + clip.height()) {
                    graphics.text(font, line, clip.x(), y, 0xFFFFFFFF, true); links.line(font, line, clip.x(), y, clip, text);
                }
                y += font.lineHeight + 2;
            }
            graphics.disableScissor();
        }
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (!tooltip.retains(mouseX, mouseY)) {
            var link = links.at(mouseX, mouseY);
            if (link == null) tooltip.clear(); else tooltip.show("link:" + link, text.detail(link), new Rect(mouseX, mouseY, 1, 1), mouseX + 4, mouseY + 4);
        }
        links.highlight(graphics, focusedLink == null ? links.at(mouseX, mouseY) : focusedLink);
        tooltip.draw(graphics, font, width, height, text, focusedLink == null ? tooltip.linkAt(mouseX, mouseY) : focusedLink);
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (tooltip.contains(x, y)) tooltip.scroll(vertical, font); else scroll = Math.max(0, scroll - (int) (vertical * 24));
        return true;
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        var link = tooltip.linkAt(event.x(), event.y()); if (link == null && !tooltip.contains(event.x(), event.y())) link = links.at(event.x(), event.y());
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && link != null) { open(link); return true; }
        return super.mouseClicked(event, doubleClick);
    }
}
