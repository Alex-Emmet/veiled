package net.methanium.veiled.client.screen.book.screen;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.dashboard.SetupLayout;
import net.methanium.veiled.client.screen.setup.dashboard.MatchSetupOwnedScreen;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.presentation.*;
import net.methanium.veiled.client.setup.*;
import net.methanium.veiled.client.screen.book.workspace.BookAndLetterScreen;
import net.methanium.veiled.client.screen.book.reference.RoleBookText;
import net.methanium.veiled.client.screen.book.reference.RoleBookTextRenderer;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.methanium.veiled.client.screen.setup.settings.GameSettingListScreen;
import net.methanium.veiled.client.screen.setup.settings.GameSettingsViewConsumer;

import net.methanium.veiled.client.screen.setup.roster.RoleScoreText;
import net.methanium.veiled.client.screen.setup.roster.RosterSetupScreen;

import net.methanium.veiled.client.screen.widgets.VerticalScrollState;

import net.methanium.veiled.client.setup.ClientRosterSetupState;
import net.methanium.veiled.network.payload.setup.roster.SetRoleEnabledPayload;
import net.methanium.veiled.network.view.setup.roster.RoleSetupEntryView;
import net.methanium.veiled.network.view.gameplay.publicview.RolePublicView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.ChatFormatting;
import net.methanium.veiled.client.presentation.VeiledRoleText;

public final class RoleInfoScreen extends VeiledSubScreen implements GameSettingsViewConsumer, MatchSetupOwnedScreen {
    private final RolePublicView role;
    private final net.methanium.veiled.client.screen.book.BookWorkspaceToken referenceWorkspace;
    private final VerticalScrollState scroll = new VerticalScrollState();
    private int contentHeight;
    private int abilityTop;
    private int afterDeathTop;
    public RoleInfoScreen(Screen back, RolePublicView role) {
        this(back, role, null);
    }
    public RoleInfoScreen(Screen back, RolePublicView role, net.methanium.veiled.client.screen.book.BookWorkspaceToken referenceWorkspace) {
        super(back, net.methanium.veiled.client.presentation.VeiledRoleText.roleName(role));
        this.role = role;
        this.referenceWorkspace = referenceWorkspace;
        RoomNavigation.child(back, this);
    }
    @Override public boolean isPauseScreen() {
        return !(backScreen() instanceof MatchSetupOwnedScreen) && super.isPauseScreen();
    }

    @Override
    public void refreshFromView() { clearWidgets(); init(); }
    @Override public void refreshFromGameSettings() { refreshFromView(); }

    private java.util.List<net.methanium.veiled.network.view.setup.settings.GameSettingEntryView> roleSettings() {
        if (net.methanium.veiled.client.observer.ObserverReferenceNavigation.match(this) != null) return java.util.List.of();
        if (ClientRosterSetupState.entry(role.id()).isEmpty()) return java.util.List.of();
        var settings = SetupDashboardModel.get().settingsView();
        return settings == null ? java.util.List.of() : settings.settings().stream()
            .filter(entry -> net.methanium.veiled.config.settings.GameSettingCatalog.require(entry.id()).ownerRoleId()
                .filter(role.id()::equals).isPresent()).toList();
    }

    @Override
    protected void init() {
        addSetupControls();
        if (!roleSettings().isEmpty()) {
            Button configure = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.role.configure"),
                ignored -> minecraft.gui.setScreen(new GameSettingListScreen(this,
                    Component.translatable("screen.veiled.role.rules", VeiledRoleText.roleName(role)),
                    key -> key.ownerRoleId().filter(role.id()::equals).isPresent())))
                .bounds(SetupLayout.left(width), 70, SetupLayout.contentWidth(width), 20).build());
            configure.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                Component.translatable("tooltip.veiled.role.configure")));
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> goBack())
            .bounds(SetupLayout.left(width), SetupLayout.footerY(height), SetupLayout.contentWidth(width), 20).build());
    }

    private void addSetupControls() {
        if (net.methanium.veiled.client.observer.ObserverReferenceNavigation.match(this) != null) return;
        var view = SetupDashboardModel.get().rosterView();
        RoleSetupEntryView entry = view == null ? null : view.roles().stream().filter(e -> e.role().id().equals(role.id())).findFirst().orElse(null);
        if (entry == null) return;
        boolean enabled = SetupDashboardModel.get().enabled(entry);
        Button toggle = Button.builder(Component.translatable(enabled
                ? "screen.veiled.roster_setup.disable" : "screen.veiled.roster_setup.enable"), ignored ->
            net.methanium.veiled.client.setup.ClientSetupOperations.send(new SetRoleEnabledPayload(role.id(), !enabled)))
            .bounds(SetupLayout.right(width) - 104, 32, 104, 20).build();
        toggle.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable(
            entry.enabled() ? "tooltip.veiled.roster.role.disable" : "tooltip.veiled.roster.role.enable")));
        addRenderableWidget(toggle);
        toggle.active = !SetupDashboardModel.get().busy();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int left = SetupLayout.left(width), contentWidth = SetupLayout.contentWidth(width);
        RoleSetupEntryView entry = ClientRosterSetupState.entry(role.id()).orElse(null);
        if (entry != null) {
            var status = RosterSetupScreen.eligibilityText(entry);
            graphics.text(font, font.substrByWidth(status, Math.max(1, contentWidth - 110)).getString(),
                left, 38, entry.impossible() ? 0xFFFF5555 : entry.guaranteed() ? 0xFF55FF55 : 0xFFAAAAAA, false);
            if (mouseX >= left && mouseX < left + contentWidth - 110 && mouseY >= 32 && mouseY < 52)
                graphics.setTooltipForNextFrame(font, status, mouseX, mouseY);
        }
        int top = roleSettings().isEmpty() ? 64 : 100;
        if (role.id().equals("general") && !roleSettings().isEmpty()) {
            var setting = roleSettings().getFirst();
            graphics.text(font, Component.translatable("screen.veiled.role.general.deadline",
                Component.translatable(setting.effectiveValue().equals("0")
                    ? "screen.veiled.role.general.deadline.default" : "screen.veiled.role.general.deadline.day", setting.effectiveValue())),
                left, 56, 0xFFAAAAAA, false);
        }
        scroll.clamp(contentHeight, Math.max(0, height - top - 44));
        graphics.enableScissor(left, top, left + contentWidth, height - 44);
        int y = top - scroll.offset();
        Component identity = Component.empty().append(VeiledRoleText.archetype(role))
            .append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY)).append(VeiledRoleText.team(role));
        graphics.text(font, identity, left, y, 0xFFFFFFFF, true);
        y += font.lineHeight + 7;
        graphics.text(font, VeiledRoleText.timing(role), left, y, 0xFFFFFFFF, true);
        if (y >= top && y + font.lineHeight <= height - 44) {
            net.methanium.veiled.client.onboarding.ClientOnboarding.roleDetailVisible(role.id());
            net.methanium.veiled.client.onboarding.OnboardingExposure.referenceDetailVisible(referenceWorkspace);
        }
        y += font.lineHeight + 8;
        graphics.text(font, Component.translatable("screen.veiled.role.ability").withStyle(ChatFormatting.BOLD), left, y, 0xFFFFFFFF, true);
        y += font.lineHeight + 3;
        abilityTop = y;
        y = RoleBookTextRenderer.drawWrapped(graphics, font,
             RoleBookText.translated(role.ability()).copy().withStyle(ChatFormatting.WHITE), left, y, contentWidth);
        if (abilityTop >= top && y <= height - 44
                && net.methanium.veiled.client.onboarding.OnboardingActionConcepts.changesCountedVote(role.id()))
            net.methanium.veiled.client.onboarding.OnboardingExposure.voteModifierVisible();
        y += 7;
        graphics.text(font, Component.translatable("screen.veiled.role.after_death").withStyle(ChatFormatting.GRAY, ChatFormatting.BOLD), left, y, 0xFFFFFFFF, true);
        y += font.lineHeight + 3;
        afterDeathTop = y;
        y = RoleBookTextRenderer.drawWrapped(graphics, font,
             RoleBookText.translated(role.afterDeath()).copy().withStyle(ChatFormatting.GRAY), left, y, contentWidth);
        y += 9;
        drawScores(graphics, left, y);
        contentHeight = y + 3 * (font.lineHeight + 4) - top + scroll.offset();
        graphics.disableScissor();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        int top = roleSettings().isEmpty() ? 64 : 100;
        if (event.button() == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT && event.y() >= top && event.y() < height - 44) {
            var target = RoleBookText.targetAt(font, RoleBookText.translated(role.ability()), SetupLayout.contentWidth(width),
                event.x() - SetupLayout.left(width), event.y() - abilityTop);
            if (target == null) target = RoleBookText.targetAt(font, RoleBookText.translated(role.afterDeath()), SetupLayout.contentWidth(width),
                event.x() - SetupLayout.left(width), event.y() - afterDeathTop);
            if (target instanceof RoleBookText.Target.Role link) {
                var match = net.methanium.veiled.client.observer.ObserverReferenceNavigation.match(this);
                var reference = net.methanium.veiled.client.setup.ClientBookReferenceState.viewForMatch(match);
                var linkedRole = reference == null ? null : reference.roles().stream()
                    .filter(value -> value.id().equals(link.id())).findFirst().orElse(null);
                if (linkedRole != null) { minecraft.gui.setScreen(new RoleInfoScreen(this, linkedRole)); return true; }
            }
            if (target instanceof RoleBookText.Target.Term term && minecraft.player != null) {
                if (RoomNavigation.required()) { RoomNavigation.openTerm(term.id()); return true; }
                var match = net.methanium.veiled.client.observer.ObserverReferenceNavigation.match(this);
                if (match != null) {
                    var book = new net.methanium.veiled.client.observer.ObserverBookScreen(this, match);
                    minecraft.gui.setScreen(book);
                    book.openTerm(term.id());
                    return true;
                }
                var book = new BookAndLetterScreen<>(minecraft.player.containerMenu, minecraft.player, this);
                minecraft.gui.setScreen(book);
                book.openTerm(term.id());
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return scroll.scroll(vertical, contentHeight, Math.max(0, height - (roleSettings().isEmpty() ? 108 : 144)))
            || super.mouseScrolled(x, y, horizontal, vertical);
    }

    private void drawScores(GuiGraphicsExtractor graphics, int x, int y) {
        var collector = graphics.textRenderer(GuiGraphicsExtractor.HoveredTextEffects.TOOLTIP_ONLY);
        collector.accept(x, y, RoleScoreText.metric("complexity", role.complexity()).withStyle(ChatFormatting.GRAY).getVisualOrderText());
        collector.accept(x, y + font.lineHeight + 4,
            RoleScoreText.metric("stability", role.stability()).withStyle(ChatFormatting.GRAY).getVisualOrderText());
        Object mimicry = role.mimicry() < 0 || !role.team().equals("GOOD")
            ? Component.translatable("screen.veiled.role.not_applicable") : role.mimicry();
        collector.accept(x, y + 2 * (font.lineHeight + 4),
            RoleScoreText.metric("mimicry", mimicry).withStyle(ChatFormatting.GRAY).getVisualOrderText());
    }
}
