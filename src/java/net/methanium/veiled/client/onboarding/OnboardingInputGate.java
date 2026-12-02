package net.methanium.veiled.client.onboarding;


import com.mojang.blaze3d.platform.InputConstants;
import java.util.function.BooleanSupplier;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.methanium.veiled.client.MenuInputCapture;
import net.methanium.veiled.client.voice.SvcClientUiAdapter;
import net.methanium.veiled.client.onboarding.OnboardingAnchors.Id;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientNightInput;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

final class OnboardingInputGate {
    record Hooks(BooleanSupplier dismiss, BooleanSupplier replay) {}
    private OnboardingInputGate() {}

    static void register(KeyMapping skip, KeyMapping replay, Hooks callbacks) {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            var guard = Veiled.id("onboarding_input_guard");
            var keys = ScreenKeyboardEvents.allowKeyPress(screen);
            keys.addPhaseOrdering(guard, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
            keys.register(guard, (current, event) -> {
                if (SvcClientUiAdapter.reservesTutorialInput(event) || VeiledKeyMappings.isGameplayShortcut(event)) return true;
                if (OnboardingShortcutPolicy.mayHandle(current, event, skip) && callbacks.dismiss().getAsBoolean()) return false;
                if (OnboardingShortcutPolicy.mayHandle(current, event, replay) && callbacks.replay().getAsBoolean()) return false;
                if (!guided(current)) return true;
                if (event.key() == InputConstants.KEY_ESCAPE) return true;
                if (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER
                        || event.key() == InputConstants.KEY_SPACE) {
                    var runtime = ClientOnboarding.currentRuntime();
                    return runtime != null && (runtime.controls != null && runtime.controls.focused()
                        || focusedNavigation(runtime, current));
                }
                return true;
            });
            var clicks = ScreenMouseEvents.allowMouseClick(screen);
            clicks.addPhaseOrdering(guard, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
            clicks.register(guard, (current, event) -> {
                var runtime = ClientOnboarding.currentRuntime();
                if (runtime == null) return true;
                if (SvcClientUiAdapter.reservesTutorialInput(event) || VeiledKeyMappings.isGameplayShortcut(event)) return true;
                if (!MenuInputCapture.captured(current)) {
                    if (skip.matchesMouse(event) && OnboardingShortcutPolicy.available(skip) && callbacks.dismiss().getAsBoolean()) return false;
                    if (replay.matchesMouse(event) && OnboardingShortcutPolicy.available(replay) && callbacks.replay().getAsBoolean()) return false;
                }
                if (runtime.controls != null && runtime.controls.click(event)) return false;
                if (!guided(current)) return true;
                var anchor = navigation(runtime, current);
                return anchor != null && event.button() == InputConstants.MOUSE_BUTTON_LEFT && anchor.contains(event.x(), event.y());
            });
            var characters = ScreenKeyboardEvents.allowCharType(screen);
            characters.addPhaseOrdering(guard, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
            characters.register(guard, (current, event) -> !guided(current));
        });
    }

    static boolean guided(Screen screen) {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime == null) return false;
        var client = Minecraft.getInstance();
        var view = ClientGameState.view();
        var room = net.methanium.veiled.client.setup.ClientRoomState.view();
        return navigation(runtime, screen) != null && OnboardingTriggers.PROGRESS.preference("guidedNavigationEnabled")
            && screen != null && !MenuInputCapture.captured(screen) && client.gui.screen() == screen && runtime.anchors.captionTick > 0 && runtime.exposures.tickCount - runtime.anchors.captionTick <= 1
            && runtime.rendered && OnboardingPolicy.visible(client) && view != null && !runtime.participant.ended && view.matchId().equals(runtime.participant.match)
            && ClientRoomSession.token().equals(runtime.participant.connection) && java.util.Objects.equals(runtime.participant.roomEpoch, room == null ? null : room.roomEpoch())
            && (room == null || room.surface() == net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface.ACTIVE_PARTICIPANT
                && runtime.participant.match.equals(room.matchId()))
            && net.methanium.veiled.client.hud.ClientUiState.lastError() == null && !ClientNightInput.from(view).hasRequiredChoice()
            && view.prompts().stream().noneMatch(prompt -> prompt.canAnswer())
            && (view.vote() == null || !view.vote().yourTurn()) && (view.earlyEndVote() == null || !view.earlyEndVote().active())
            && (view.requiredPosition() == null || view.requiredPosition().atRequiredPosition());
    }

    private static OnboardingAnchors.Lease navigation(OnboardingRuntime runtime, Screen screen) {
        Id anchor = switch (runtime.active) {
            case "role.read" -> runtime.waitingForRoleLink ? Id.ROLE_LINK : null;
            case "ability.find" -> runtime.waitingForNavigation ? Id.SELECTOR : null;
            case null, default -> null;
        };
        return anchor == null || anchor.purpose != OnboardingAnchors.Purpose.READ_ONLY_NAVIGATION ? null : runtime.anchors.current(anchor, screen);
    }

    private static boolean focusedNavigation(OnboardingRuntime runtime, Screen screen) {
        var anchor = navigation(runtime, screen);
        if (anchor == null || anchor.widget() == null) return false;
        net.minecraft.client.gui.components.events.GuiEventListener focused = screen.getFocused();
        while (focused instanceof net.minecraft.client.gui.components.events.ContainerEventHandler container) focused = container.getFocused();
        return focused == anchor.widget();
    }
}
