package net.methanium.veiled.client.screen.book.screen;

import net.methanium.veiled.game.knowledge.information.grimoire.*;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.presentation.*;
import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;
import net.methanium.veiled.client.screen.book.workspace.BookAndLetterScreen;
import net.methanium.veiled.client.screen.book.reference.RoleBookText;
import net.methanium.veiled.client.screen.book.reference.RoleBookTextRenderer;
import net.methanium.veiled.client.screen.book.reference.RoleBookTermStyle;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.methanium.veiled.client.screen.widgets.VerticalScrollState;

import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.PlainTextButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.client.input.MouseButtonEvent;
import net.methanium.veiled.game.knowledge.information.grimoire.GrimoireEntry;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.client.presentation.ClientText;
import net.methanium.veiled.client.presentation.VeiledRoleText;
import net.methanium.veiled.presentation.text.GameTerm;

public final class GrimoireScreen extends VeiledSubScreen {
    private List<GrimoireEntry> entries;
    private net.methanium.veiled.client.observer.GrimoireDisplayModel display;
    private final java.util.function.Supplier<net.methanium.veiled.client.observer.GrimoireDisplayModel> source;
    private final boolean live;
    private final VerticalScrollState scroll = new VerticalScrollState();

    public GrimoireScreen(Screen back, List<GrimoireEntry> entries) {
        this(back, frozen(entries), false);
    }

    private static net.methanium.veiled.client.observer.GrimoireDisplayModel frozen(List<GrimoireEntry> entries) {
        var view = ClientGameState.view();
        var names = view == null ? java.util.Map.<java.util.UUID, String>of() : view.players().stream()
            .collect(java.util.stream.Collectors.toMap(net.methanium.veiled.network.view.gameplay.publicview.PlayerPublicView::id,
                net.methanium.veiled.network.view.gameplay.publicview.PlayerPublicView::name));
        return new net.methanium.veiled.client.observer.GrimoireDisplayModel(
            view == null ? null : view.matchId(), names, entries, 0, 0);
    }

    private GrimoireScreen(Screen back, net.methanium.veiled.client.observer.GrimoireDisplayModel model, boolean live) {
        super(back, Component.translatable("ui.veiled.grimoire"));
        this.live = live;
        source = live ? net.methanium.veiled.client.observer.ClientObserverGrimoireState::view : () -> model;
        display = java.util.Objects.requireNonNull(model);
        entries = display.entries();
        RoomNavigation.child(back, this);
    }

    public static GrimoireScreen observer(Screen back) {
        return new GrimoireScreen(back, net.methanium.veiled.client.observer.ClientObserverGrimoireState.view(), true);
    }

    private net.methanium.veiled.network.view.gameplay.publicview.RolePublicView role(String id) {
        var reference = ClientBookReferenceState.viewForMatch(display.matchId());
        return reference == null ? null : reference.roles().stream().filter(value -> value.id().equals(id)).findFirst().orElse(null);
    }

    @Override public void tick() {
        super.tick();
        if (!live) return;
        var next = source.get();
        if (next == null) { minecraft.gui.setScreen(null); return; }
        if (next.revision() != display.revision() || next.publicRevision() != display.publicRevision()) {
            display = next;
            entries = next.entries();
            refreshFromView();
        }
    }
    @Override public boolean isPauseScreen() { return live ? false : super.isPauseScreen(); }


    private int contentWidth() { return Math.max(1, Math.min(400, width - 40)); }
    private int viewportHeight() { return Math.max(0, height - 78); }

    private Component statuses(GrimoireEntry entry) {
        if (entry.marks().isEmpty()) return Component.translatable("knowledge.veiled.grimoire.no_modifiers");
        var text = Component.empty();
        for (var mark : entry.marks()) {
            if (!text.getSiblings().isEmpty()) text.append(" · ");
            Component status = switch (mark.type()) {
                case STATUS -> mark.detailId().equals("poisoned")
                    ? RoleBookTermStyle.style(GameTerm.POISONED, Component.translatable("status.veiled." + mark.detailId()))
                    : Component.translatable("status.veiled." + mark.detailId());
                case PROTECTED -> RoleBookTermStyle.style(GameTerm.PROTECTION,
                    Component.translatable("knowledge.veiled.grimoire.protected"));
                case MURDER_TARGET -> Component.translatable("knowledge.veiled.grimoire.murder_target");
                case BADGE -> Component.translatable(
                    net.methanium.veiled.game.knowledge.presentation.GrimoireBadgeDescriptions.translationKey(mark.detailId()), mark.detailId());
            };
            text.append(status);
        }
        return text;
    }

    private int rowHeight(GrimoireEntry entry) {
        return font.lineHeight * 3 + 14 + font.split(statuses(entry), contentWidth()).size() * font.lineHeight;
    }

    private int contentHeight() { return entries.stream().mapToInt(this::rowHeight).sum(); }

    @Override
    protected void init() {
        scroll.clamp(contentHeight(), viewportHeight());
        int left = (width - contentWidth()) / 2;
        int y = 34 - scroll.offset();
        for (var entry : entries) {
            var roleView = role(entry.roleId());
            int roleY = y + font.lineHeight + 2;
            if (roleView != null && roleY >= 34 && roleY + font.lineHeight <= height - 44) {
                Component role = VeiledRoleText.roleName(roleView);
                var button = addRenderableWidget(new PlainTextButton(left, roleY,
                    Math.min(contentWidth(), font.width(role)), font.lineHeight, role,
                    ignored -> minecraft.gui.setScreen(new RoleInfoScreen(this, roleView)), font));
                button.setTooltip(Tooltip.create(Component.translatable("tooltip.veiled.role.open")));
            }
            y += rowHeight(entry);
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), button -> goBack())
            .bounds(width / 2 - 100, height - 34, 200, 20).build());
    }

    @Override
    public void refreshFromView() { clearWidgets(); init(); }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (!scroll.scroll(vertical, contentHeight(), viewportHeight())) return super.mouseScrolled(x, y, horizontal, vertical);
        refreshFromView();
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT && event.y() >= 34 && event.y() < height - 44) {
            int left = (width - contentWidth()) / 2;
            int y = 34 - scroll.offset();
            for (var entry : entries) {
                var roleView = role(entry.roleId());
                Component role = roleView == null ? ClientText.role(entry.roleId()) : VeiledRoleText.roleName(roleView);
                int lifeLeft = left + font.width(role) + 12;
                Component life = RoleBookTermStyle.style(entry.alive() ? GameTerm.LIVING : GameTerm.DEAD,
                    Component.translatable(entry.alive() ? "status.veiled.alive" : "status.veiled.dead"));
                String term = RoleBookText.termAt(font, life, Math.max(1, contentWidth() - font.width(role) - 12),
                    event.x() - lifeLeft, event.y() - y - font.lineHeight - 2);
                if (term == null) term = RoleBookText.termAt(font, statuses(entry), contentWidth(),
                    event.x() - left, event.y() - y - font.lineHeight * 3 - 6);
                if (term != null && minecraft.player != null) {
                    if (RoomNavigation.required()) { RoomNavigation.openTerm(term); return true; }
                    if (live) {
                        var book = new net.methanium.veiled.client.observer.ObserverBookScreen(this, display.matchId());
                        minecraft.gui.setScreen(book);
                        book.openTerm(term);
                        return true;
                    }
                    var book = new BookAndLetterScreen<>(minecraft.player.containerMenu, minecraft.player, this);
                    minecraft.gui.setScreen(book);
                    book.openTerm(term);
                    return true;
                }
                y += rowHeight(entry);
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int left = (width - contentWidth()) / 2;
        graphics.enableScissor(left, 34, left + contentWidth(), height - 44);
        int y = 34 - scroll.offset();
        for (var entry : entries) {
            String player = display.names().getOrDefault(entry.player(), entry.player().toString());
            graphics.text(font, Component.literal(player), left, y, 0xFFFFFFFF, false);
            var roleView = role(entry.roleId());
            Component role = roleView == null ? ClientText.role(entry.roleId()) : VeiledRoleText.roleName(roleView);
            int roleY = y + font.lineHeight + 2;
            if (roleView == null || roleY < 34 || roleY + font.lineHeight > height - 44)
                graphics.text(font, role, left, roleY, 0xFFFFFFFF, false);
            Component life = RoleBookTermStyle.style(entry.alive() ? GameTerm.LIVING : GameTerm.DEAD,
                Component.translatable(entry.alive() ? "status.veiled.alive" : "status.veiled.dead"));
            RoleBookTextRenderer.drawWrapped(graphics, font, life,
                left + font.width(role) + 12, roleY, Math.max(1, contentWidth() - font.width(role) - 12));
            graphics.text(font, Component.translatable("team.veiled." + entry.team().toLowerCase(java.util.Locale.ROOT))
                .withStyle(VeiledRoleText.teamColor(entry.team())), left, y + font.lineHeight * 2 + 4, 0xFFFFFFFF, false);
            RoleBookTextRenderer.drawWrapped(graphics, font, statuses(entry), left,
                y + font.lineHeight * 3 + 6, contentWidth());
            y += rowHeight(entry);
        }
        graphics.disableScissor();
    }
}
