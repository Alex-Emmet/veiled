package net.methanium.veiled.client.voice;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** What the lobby's voice buttons show and do. */
public final class RoomVoiceControls {
    public record Control(Component label, Component help, boolean active, Identifier icon) {}

    private RoomVoiceControls() {}

    private static Identifier icon(String name) {
        return SvcClientUiAdapter.supported() ? Identifier.fromNamespaceAndPath("voicechat", "textures/icons/" + name + ".png") : null;
    }
    public static Control microphone() {
        var state = VoiceUiState.current();
        boolean active = state.supported() && (state.pushToTalk() || state.microphoneAvailable());
        return new Control(Component.translatable(state.pushToTalk() ? "screen.veiled.voice.push_to_talk"
            : state.muted() ? "screen.veiled.voice.unmute" : "screen.veiled.voice.mute"), state.pushToTalk()
                ? Component.translatable("screen.veiled.voice.ptt_binding", SvcClientUiAdapter.talkKey())
                : Component.translatable(active ? "screen.veiled.voice.microphone_help" : "screen.veiled.voice.unavailable"),
            active, icon(state.muted() ? "microphone_off" : "microphone"));
    }
    public static void pressMicrophone(Screen origin) {
        if (SvcClientUiAdapter.activationMode().equals("PUSH_TO_TALK")) SvcClientUiAdapter.open(origin);
        else if (SvcClientUiAdapter.canToggleMicrophone()) SvcClientUiAdapter.toggleMicrophone();
    }
    public static Control voice() {
        var state = VoiceUiState.current();
        return new Control(Component.translatable(state.disabled() ? "screen.veiled.voice.enable" : "screen.veiled.voice.disable"),
            state.voiceAvailable() ? null : Component.translatable("screen.veiled.voice.unavailable"), state.voiceAvailable(), null);
    }
    public static void pressVoice() { if (SvcClientUiAdapter.canToggleVoiceChat()) SvcClientUiAdapter.toggleVoiceChat(); }

    public static void tutorialVisible(Screen screen) {
        if (!SvcClientUiAdapter.supported()) return;
        net.methanium.veiled.client.onboarding.OnboardingExposure.roomTopic(screen, "voice.setup", SvcClientUiAdapter.activationMode());
        net.methanium.veiled.client.onboarding.OnboardingExposure.roomTopic(screen, "voice.audience", SvcClientUiAdapter.activationMode());
    }
}
