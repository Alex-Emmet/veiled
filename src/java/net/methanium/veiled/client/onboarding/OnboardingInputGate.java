package net.methanium.veiled.client.onboarding;

import static net.methanium.veiled.client.onboarding.OnboardingAnchors.*;
import static net.methanium.veiled.client.onboarding.OnboardingExposure.tickCount;
import static net.methanium.veiled.client.onboarding.OnboardingMatchContext.*;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientNightInput;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

final class OnboardingInputGate {
    record Hooks(Supplier<String> active, BooleanSupplier waitingNavigation, BooleanSupplier waitingRoleLink,
            Runnable dismiss, BooleanSupplier replay) {}
    private static Hooks hooks;
    private OnboardingInputGate() {}

    static void register(KeyMapping skip, KeyMapping replay, Hooks callbacks) {
        hooks = callbacks;
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            var guard = Veiled.id("onboarding_input_guard");
            var keys = ScreenKeyboardEvents.allowKeyPress(screen);
            keys.addPhaseOrdering(guard, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
            keys.register(guard, (current, event) -> {
                if (skip.matches(event) && hooks.active().get() != null) { hooks.dismiss().run(); return false; }
                if (replay.matches(event) && hooks.replay().getAsBoolean()) return false;
                if (!guided(current)) return true;
                if (net.methanium.veiled.client.voice.SvcClientUiAdapter.matches(event, current)) return true;
                if (event.key() == InputConstants.KEY_ESCAPE) return true;
                if (VeiledKeyMappings.isGameplayShortcut(event)) return net.methanium.veiled.client.BookGameplayInput.permits(current, event);
                if (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER
                        || event.key() == InputConstants.KEY_SPACE) return guidedSelector(current) && focusedNavigation(current);
                return true;
            });
            var clicks = ScreenMouseEvents.allowMouseClick(screen);
            clicks.addPhaseOrdering(guard, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
            clicks.register(guard, (current, event) -> {
                if (hooks.active().get() != null && skipScreen == current && skipBounds != null && tickCount - skipTick <= 2
                        && event.button() == InputConstants.MOUSE_BUTTON_LEFT && skipBounds.contains(event.x(), event.y())) {
                    hooks.dismiss().run();
                    return false;
                }
                if (!guided(current)) return true;
                if (net.methanium.veiled.client.voice.SvcClientUiAdapter.matches(event, current)) return true;
                if (VeiledKeyMappings.isGameplayShortcut(event)) return net.methanium.veiled.client.BookGameplayInput.permits(current, event);
                return event.button() == InputConstants.MOUSE_BUTTON_LEFT
                    && (guidedSelector(current) && navigationTarget.isMouseOver(event.x(), event.y())
                        || "role.read".equals(hooks.active().get()) && roleLinkHit != null && roleLinkHit.test(event.x(), event.y()));
            });
            var characters = ScreenKeyboardEvents.allowCharType(screen);
            characters.addPhaseOrdering(guard, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
            characters.register(guard, (current, event) -> !guided(current));
        });
    }

    static boolean guided(Screen screen) {
        if (hooks == null) return false;
        var client = Minecraft.getInstance();
        var view = ClientGameState.view();
        var room = net.methanium.veiled.client.setup.ClientRoomState.view();
        boolean roleTarget = hooks.waitingRoleLink().getAsBoolean() && "role.read".equals(hooks.active().get()) && anchorScreen == screen
            && tickCount - anchorTick <= 2 && !roleLinkBounds.isEmpty() && roleLinkHit != null;
        return (roleTarget || guidedSelector(screen)) && OnboardingTriggers.PROGRESS.preference("guidedNavigationEnabled")
            && client.gui.screen() == screen && captionTick > 0 && tickCount - captionTick <= 1
            && client.getWindow().isFocused() && !client.getWindow().isIconified() && view != null && !ended && view.matchId().equals(match)
            && ClientRoomSession.token().equals(connection) && java.util.Objects.equals(roomEpoch, room == null ? null : room.roomEpoch())
            && (room == null || room.surface() == net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface.ACTIVE_PARTICIPANT
                && match.equals(room.matchId()))
            && net.methanium.veiled.client.hud.ClientUiState.lastError() == null && !ClientNightInput.from(view).hasRequiredChoice()
            && view.prompts().stream().noneMatch(prompt -> prompt.canAnswer())
            && (view.vote() == null || !view.vote().yourTurn()) && (view.earlyEndVote() == null || !view.earlyEndVote().active())
            && (view.requiredPosition() == null || view.requiredPosition().atRequiredPosition());
    }

    private static boolean guidedSelector(Screen screen) {
        return hooks.waitingNavigation().getAsBoolean() && "ability.find".equals(hooks.active().get()) && navigationScreen == screen
            && navigationTarget != null && navigationTarget.visible && navigationTarget.active
            && screen.children().contains(navigationTarget)
            && navigationBounds != null && tickCount - navigationTick <= 2;
    }

    private static boolean focusedNavigation(Screen screen) {
        net.minecraft.client.gui.components.events.GuiEventListener focused = screen.getFocused();
        while (focused instanceof net.minecraft.client.gui.components.events.ContainerEventHandler container) focused = container.getFocused();
        return focused == navigationTarget;
    }

    static List<UiRect> bounds(Screen screen) { return guidedSelector(screen) ? List.of(navigationBounds) : roleLinkBounds; }
}
