package net.methanium.veiled.client.screen;

import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.PlainTextButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.client.input.MouseButtonEvent;
import net.methanium.veiled.game.information.GrimoireEntry;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.ClientBookReferenceState;
import net.methanium.veiled.client.ClientText;
import net.methanium.veiled.client.VeiledRoleText;
import net.methanium.veiled.text.GameTerm;

public final class GrimoireScreen extends VeiledSubScreen {
    private final List<GrimoireEntry> entries;
    private final VerticalScrollState scroll = new VerticalScrollState();

    public GrimoireScreen(Screen back, List<GrimoireEntry> entries) {
        super(back, Component.translatable("ui.veiled.grimoire"));
        this.entries = List.copyOf(entries);
        RoomNavigation.child(back, this);
    }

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
                case BADGE -> Component.literal(mark.detailId().replace('_', ' '));
            };
            text.append(status);
        }
        return text;
    }

    private int rowHeight(GrimoireEntry entry) {
        return font.lineHeight * 2 + 12 + font.split(statuses(entry), contentWidth()).size() * font.lineHeight;
    }

    private int contentHeight() { return entries.stream().mapToInt(this::rowHeight).sum(); }

    @Override
    protected void init() {
        scroll.clamp(contentHeight(), viewportHeight());
        int left = (width - contentWidth()) / 2;
        int y = 34 - scroll.offset();
        for (var entry : entries) {
            var roleView = ClientBookReferenceState.role(entry.roleId()).orElse(null);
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
                var roleView = ClientBookReferenceState.role(entry.roleId()).orElse(null);
                Component role = roleView == null ? ClientText.role(entry.roleId()) : VeiledRoleText.roleName(roleView);
                int lifeLeft = left + font.width(role) + 12;
                Component life = RoleBookTermStyle.style(entry.alive() ? GameTerm.LIVING : GameTerm.DEAD,
                    Component.translatable(entry.alive() ? "status.veiled.alive" : "status.veiled.dead"));
                String term = RoleBookText.termAt(font, life, Math.max(1, contentWidth() - font.width(role) - 12),
                    event.x() - lifeLeft, event.y() - y - font.lineHeight - 2);
                if (term == null) term = RoleBookText.termAt(font, statuses(entry), contentWidth(),
                    event.x() - left, event.y() - y - font.lineHeight * 2 - 4);
                if (term != null && minecraft.player != null) {
                    if (RoomNavigation.required()) { RoomNavigation.openTerm(term); return true; }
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
        var view = ClientGameState.view();
        int y = 34 - scroll.offset();
        for (var entry : entries) {
            String player = view == null ? entry.player().toString() : view.players().stream()
                .filter(value -> value.id().equals(entry.player())).map(value -> value.name())
                .findFirst().orElse(entry.player().toString());
            graphics.text(font, Component.literal(player), left, y, 0xFFFFFFFF, false);
            var roleView = ClientBookReferenceState.role(entry.roleId()).orElse(null);
            Component role = roleView == null ? ClientText.role(entry.roleId()) : VeiledRoleText.roleName(roleView);
            int roleY = y + font.lineHeight + 2;
            if (roleView == null || roleY < 34 || roleY + font.lineHeight > height - 44)
                graphics.text(font, role, left, roleY, 0xFFFFFFFF, false);
            Component life = RoleBookTermStyle.style(entry.alive() ? GameTerm.LIVING : GameTerm.DEAD,
                Component.translatable(entry.alive() ? "status.veiled.alive" : "status.veiled.dead"));
            RoleBookTextRenderer.drawWrapped(graphics, font, life,
                left + font.width(role) + 12, roleY, Math.max(1, contentWidth() - font.width(role) - 12));
            RoleBookTextRenderer.drawWrapped(graphics, font, statuses(entry), left,
                y + font.lineHeight * 2 + 4, contentWidth());
            y += rowHeight(entry);
        }
        graphics.disableScissor();
    }
}
