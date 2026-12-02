package net.methanium.veiled.client.voice;

import java.util.function.Consumer;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

public final class RoomVoiceStrip {
    private final Button microphone, voice, settings;

    private RoomVoiceStrip(Button microphone, Button voice, Button settings) {
        this.microphone = microphone; this.voice = voice; this.settings = settings;
    }

    public static RoomVoiceStrip add(Screen origin, int width, int y, Consumer<AbstractWidget> add) {
        int w = Math.max(1, Math.min(140, (width - 16) / 3)), x = (width - w * 3) / 2;
        boolean supported = SvcClientUiAdapter.supported();
        Button microphone = button(supported, x, y, w, "microphone", b -> {
            if (SvcClientUiAdapter.activationMode().equals("PUSH_TO_TALK")) SvcClientUiAdapter.open(origin);
            else if (SvcClientUiAdapter.canToggleMicrophone()) SvcClientUiAdapter.toggleMicrophone();
        });
        Button voice = button(supported, x + w, y, w, "speaker", b -> {
            if (SvcClientUiAdapter.canToggleVoiceChat()) SvcClientUiAdapter.toggleVoiceChat();
        });
        Button settings = Button.builder(Component.translatable("screen.veiled.room.voice_controls"),
            b -> SvcClientUiAdapter.open(origin)).bounds(x + 2 * w, y, w, 20).build();
        add.accept(microphone); add.accept(voice); add.accept(settings);
        var strip = new RoomVoiceStrip(microphone, voice, settings); strip.tick(); return strip;
    }

    private static Button button(boolean supported, int x, int y, int w, String icon, Button.OnPress action) {
        var label = Component.translatable("screen.veiled.voice." + (icon.equals("microphone") ? "mute" : "disable"));
        return supported ? new VoiceIconButton(x, y, w, label,
            Identifier.fromNamespaceAndPath("voicechat", "textures/icons/" + icon + ".png"), action)
            : Button.builder(label, action).bounds(x, y, w, 20).build();
    }

    public void tutorialVisible(Screen screen) {
        if (!settings.visible || !settings.active) return;
        net.methanium.veiled.client.onboarding.OnboardingExposure.roomTopic(screen, "voice.setup", SvcClientUiAdapter.activationMode());
        net.methanium.veiled.client.onboarding.OnboardingExposure.roomTopic(screen, "voice.audience", SvcClientUiAdapter.activationMode());
    }

    public void tick() {
        var state = VoiceUiState.current();
        if (microphone instanceof VoiceIconButton icon)
            icon.texture(Identifier.fromNamespaceAndPath("voicechat", "textures/icons/" + (state.muted() ? "microphone_off" : "microphone") + ".png"));
        if (voice instanceof VoiceIconButton icon)
            icon.texture(Identifier.fromNamespaceAndPath("voicechat", "textures/icons/" + (state.disabled() ? "speaker_off" : "speaker") + ".png"));
        microphone.active = state.supported() && (state.pushToTalk() || state.microphoneAvailable());
        microphone.setMessage(Component.translatable(state.pushToTalk() ? "screen.veiled.voice.push_to_talk"
            : state.muted() ? "screen.veiled.voice.unmute" : "screen.veiled.voice.mute"));
        microphone.setTooltip(Tooltip.create(state.pushToTalk()
            ? Component.translatable("screen.veiled.voice.ptt_binding", SvcClientUiAdapter.talkKey())
            : Component.translatable(microphone.active ? "screen.veiled.voice.microphone_help" : "screen.veiled.voice.unavailable")));
        voice.active = state.voiceAvailable();
        voice.setMessage(Component.translatable(state.disabled() ? "screen.veiled.voice.enable" : "screen.veiled.voice.disable"));
        voice.setTooltip(Tooltip.create(voice.active ? voice.getMessage() : Component.translatable("screen.veiled.voice.unavailable")));
        settings.active = state.supported();
    }
}
