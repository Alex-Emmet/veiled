package net.methanium.veiled.client.voice;

import de.maxhenkel.voicechat.gui.VoiceChatScreen;
import de.maxhenkel.voicechat.gui.onboarding.OnboardingManager;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

public final class SvcClientUiAdapter {
    private static final Set<String> SCREENS = Set.of(
        "de.maxhenkel.voicechat.gui.VoiceChatScreen", "de.maxhenkel.voicechat.gui.VoiceChatSettingsScreen",
        "de.maxhenkel.voicechat.gui.audiodevice.SelectMicrophoneScreen", "de.maxhenkel.voicechat.gui.audiodevice.SelectSpeakerScreen",
        "de.maxhenkel.voicechat.gui.volume.AdjustVolumesScreen", "de.maxhenkel.voicechat.gui.group.GroupScreen",
        "de.maxhenkel.voicechat.gui.onboarding.IntroductionOnboardingScreen", "de.maxhenkel.voicechat.gui.onboarding.DeviceOnboardingScreen",
        "de.maxhenkel.voicechat.gui.onboarding.ActivationOnboardingScreen", "de.maxhenkel.voicechat.gui.onboarding.MicOnboardingScreen",
        "de.maxhenkel.voicechat.gui.onboarding.PttOnboardingScreen", "de.maxhenkel.voicechat.gui.onboarding.SkipOnboardingScreen",
        "de.maxhenkel.voicechat.gui.onboarding.SpeakerOnboardingScreen", "de.maxhenkel.voicechat.gui.onboarding.VoiceActivationOnboardingScreen",
        "de.maxhenkel.voicechat.gui.onboarding.FinalOnboardingScreen");
    private SvcClientUiAdapter() {}
    public static void open(Screen parent) {
        if (OnboardingManager.isOnboarding()) OnboardingManager.startOnboarding(parent);
        else Minecraft.getInstance().gui.setScreen(new VoiceChatScreen());
    }
    public static boolean permitted(Screen screen) { return screen != null && SCREENS.contains(screen.getClass().getName()); }
}
