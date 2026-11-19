package net.methanium.veiled.client.screen.book.workspace;
import net.methanium.veiled.client.screen.book.screen.GrimoireScreen;
import net.methanium.veiled.client.screen.book.screen.RoleInfoScreen;

import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterAction;
import net.methanium.veiled.client.screen.letters.model.LetterModel;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.methanium.veiled.client.screen.widgets.UiRect;

import com.mojang.blaze3d.platform.InputConstants;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

final class LetterReaderScreen extends LetterSubScreen {
    private final net.minecraft.client.gui.screens.Screen parent;
    private final BookAndLettersPanel panel;
    private final ClientLetterPresentationStore presentation;
    private LetterModel model;
    private LetterTextLayout.Layout text;

    LetterReaderScreen(net.minecraft.client.gui.screens.Screen parent, BookAndLettersPanel panel, LetterModel model, ClientLetterPresentationStore presentation) {
        super(parent, model.title());
        this.parent = parent;
        this.panel = panel;
        RoomNavigation.child(parent, this);
        this.model = model;
        this.presentation = presentation;
    }

    private UiRect body() { return new UiRect(4, 26, Math.max(5, width - 4), Math.max(26, height - 30)); }

    private int visibleLines() { return body().height() / font.lineHeight; }

    private int maxScroll() { return Math.max(0, text.lines() - Math.max(1, visibleLines())); }

    @Override
    protected void init() {
        text = presentation.layouts.reader(model, font, body().width());
        var state = presentation.state(model.id());
        state.scrollLine = Math.clamp(state.scrollLine, 0, maxScroll());
        int buttonWidth = Math.max(1, Math.min(200, width - 8));
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> goBack())
            .bounds((width - buttonWidth) / 2, Math.max(0, height - 24), buttonWidth, Math.min(20, height)).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        var body = body();
        graphics.fill(body.left(), body.top(), body.right(), body.bottom(), 0xFFF1E3C3);
        graphics.enableScissor(body.left(), body.top(), body.right(), body.bottom());
        var collector = graphics.textRenderer(GuiGraphicsExtractor.HoveredTextEffects.TOOLTIP_ONLY);
        int scroll = presentation.state(model.id()).scrollLine;
        boolean rendered = false;
        for (var span : text.spans()) {
            int line = span.line() - scroll;
            if (line >= 0 && line < visibleLines()) {
                collector.accept(body.left() + span.x(), body.top() + line * font.lineHeight, span.text());
                if (span.action() instanceof LetterAction.OpenTerm term) ClientLetterInbox.renderedTerm(model, term.termId());
                rendered = true;
            }
        }
        graphics.disableScissor();
        if (rendered) presentation.markRead(model);
        var view = net.methanium.veiled.client.session.ClientGameState.view();
        if (model.kind() == net.methanium.veiled.client.screen.letters.model.LetterKind.ROLE
                && view != null && view.ownRole() != null) {
            var roleId = view.ownRole().id();
            var bounds = new java.util.ArrayList<UiRect>();
            for (var span : text.spans()) {
                int line = span.line() - scroll;
                if (line < 0 || line >= visibleLines() || !(span.action() instanceof LetterAction.OpenRole role)
                        || !roleId.equals(role.roleId())) continue;
                int top = body.top() + line * font.lineHeight;
                bounds.add(new UiRect(body.left() + span.x(), top, body.left() + span.x() + span.width(), top + font.lineHeight));
            }
            net.methanium.veiled.client.onboarding.ClientOnboarding.roleLinkAnchor(this, bounds,
                (x, y) -> bounds.stream().anyMatch(rect -> rect.contains(x, y)));
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && body().contains(event.x(), event.y())) {
            int line = (int) (event.y() - body().top()) / font.lineHeight;
            if (line < visibleLines()) {
                for (var span : text.spans()) {
                    if (span.action() == null || span.line() != line + presentation.state(model.id()).scrollLine
                            || event.x() < body().left() + span.x() || event.x() >= body().left() + span.x() + span.width()) continue;
                    if (span.action() instanceof LetterAction.OpenRole role) {
                        ClientBookReferenceState.role(role.roleId()).ifPresent(view -> {
                            net.methanium.veiled.client.onboarding.OnboardingExposure.referenceLinkOpened(panel.workspaceToken());
                            net.methanium.veiled.client.onboarding.ClientOnboarding.roleLinkSelected(role.roleId());
                            minecraft.gui.setScreen(new RoleInfoScreen(this, view, panel.workspaceToken()));
                        });
                    } else if (span.action() instanceof LetterAction.OpenTerm term) {
                        net.methanium.veiled.client.onboarding.OnboardingExposure.referenceLinkOpened(panel.workspaceToken());
                        minecraft.gui.setScreen(parent);
                        panel.openTerm(term.termId());
                    } else if (span.action() instanceof LetterAction.OpenGrimoire grimoire) {
                        minecraft.gui.setScreen(new GrimoireScreen(this, grimoire.entries()));
                    }
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        var state = presentation.state(model.id());
        state.scrollLine = Math.clamp(state.scrollLine - (int) Math.signum(vertical) * 3, 0, maxScroll());
        return true;
    }

    @Override
    public void refreshFromView() {
        panel.refreshFromView();
        var updated = panel.letter(model.id());
        if (updated == null) { goBack(); return; }
        model = updated;
        rebuildWidgets();
    }
}
