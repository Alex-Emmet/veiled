package net.methanium.veiled.client.onboarding;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.onboarding.model.OnboardingScope;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

final class OnboardingSurfaceExposures {
    record Exposure(OnboardingScope scope, Screen screen, Object subject, long tick) {}

    private final OnboardingRuntime runtime;
    private final LinkedHashMap<String, Exposure> rendered = new LinkedHashMap<>();

    OnboardingSurfaceExposures(OnboardingRuntime runtime) { this.runtime = runtime; }

    void expose(OnboardingScope scope, Screen screen, String clip, Object subject) {
        if (scope == null || screen != Minecraft.getInstance().gui.screen() || !validScope(scope)
                || OnboardingTracks.catalog().topicForClip(clip) == null) return;
        rendered.put(clip, new Exposure(scope, screen, subject, runtime.exposures.tickCount));
    }

    List<String> candidates(boolean participant) {
        rendered.entrySet().removeIf(entry -> !current(entry.getValue()));
        return rendered.entrySet().stream()
            .filter(entry -> participant == (entry.getValue().scope() instanceof OnboardingScope.Participant))
            .map(java.util.Map.Entry::getKey).toList();
    }

    Exposure current(String clip) {
        var exposure = rendered.get(clip);
        return exposure == null || !current(exposure) ? null : exposure;
    }

    private boolean current(Exposure exposure) {
        return exposure.screen() == Minecraft.getInstance().gui.screen() && runtime.exposures.tickCount - exposure.tick() <= 2
            && validScope(exposure.scope());
    }

    private boolean validScope(OnboardingScope scope) {
        if (!runtime.token.equals(scope.connection())) return false;
        return switch (scope) {
            case OnboardingScope.Participant participant -> runtime.exposures.currentParticipant()
                && participant.equals(runtime.participant.scope());
            case OnboardingScope.Room room -> {
                var view = ClientRoomState.view();
                yield view != null && view.surface() == PlayerSurface.PRIVATE_ROOM && Objects.equals(room.roomEpoch(), view.roomEpoch());
            }
            case OnboardingScope.Editor editor -> {
                var view = ClientMapEditorState.view();
                yield view != null && editor.sessionId().equals(view.sessionId()) && editor.mapId().equals(view.mapId());
            }
            default -> false;
        };
    }
}
