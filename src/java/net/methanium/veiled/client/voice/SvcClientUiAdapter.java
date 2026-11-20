package net.methanium.veiled.client.voice;

import net.methanium.veiled.client.session.*;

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
    private static Screen returnTo;
    private static java.util.UUID returnBookMatch;
    private static net.methanium.veiled.client.session.ClientRoomSession.Token returnOwner;
    public static boolean supported() {
        return net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("voicechat")
            .map(mod -> mod.getMetadata().getVersion().getFriendlyString().equals("2.6.24+26.3")).orElse(false);
    }
    public static boolean canToggleMicrophone() { return supported() && Svc263Controls.canToggleMicrophone(); }
    public static boolean canToggleVoiceChat() { return supported() && Svc263Controls.canToggleVoiceChat(); }
    public static void toggleMicrophone() { if (supported()) Svc263Controls.toggleMicrophone(); }
    public static void toggleVoiceChat() { if (supported()) Svc263Controls.toggleVoiceChat(); }
    public static boolean shortcut(net.minecraft.client.input.KeyEvent event, Screen parent) {
        return supported() && !permitted(parent) && Svc263Controls.shortcut(event,parent);
    }
    public static boolean reservesTutorialInput(net.minecraft.client.input.KeyEvent event) {
        return supported() && Svc263Controls.reservesTutorialInput(event);
    }

    public static boolean reservesTutorialInput(net.minecraft.client.input.MouseButtonEvent event) {
        return supported() && Svc263Controls.reservesTutorialInput(event);
    }

    public static boolean matches(net.minecraft.client.input.KeyEvent event,Screen parent){return supported() && !permitted(parent) && Svc263Controls.matches(event);}
    public static boolean matches(net.minecraft.client.input.MouseButtonEvent event,Screen parent){return supported() && !permitted(parent) && Svc263Controls.matches(event);}
    public static boolean shortcut(net.minecraft.client.input.MouseButtonEvent event,Screen parent){return supported() && !permitted(parent) && Svc263Controls.shortcut(event,parent);}
    public static net.minecraft.network.chat.Component talkKey(){return supported()?Svc263Controls.talkKey():net.minecraft.network.chat.Component.translatable("key.keyboard.unknown");}
    public static String activationMode(){return supported()?Svc263Controls.activationMode():"UNAVAILABLE";}
    public static void open(Screen parent) {
        if (!supported()) return;
        returnTo=parent;
        returnBookMatch = net.methanium.veiled.client.BookGameplayInput.eligible(parent) ? ClientGameState.view().matchId() : null;
        returnOwner=net.methanium.veiled.client.session.ClientRoomSession.token();
        Pinned.open(parent);
    }
    public static Screen returning(Screen previous, Screen requested) {
        if (returnOwner == null || !returnOwner.equals(net.methanium.veiled.client.session.ClientRoomSession.token())
                || !net.methanium.veiled.client.screen.setup.room.RoomNavigation.required()
                    && !(returnTo instanceof net.methanium.veiled.client.screen.recap.MatchRecapScreen recap && recap.ownsConnection())
                    && !validBookReturn()) {
            clear(); return requested;
        }
        if (requested == null && permitted(previous)) { var parent=returnTo; clear(); return parent; }
        return requested;
    }
    private static boolean validBookReturn() {
        var view = ClientGameState.view();
        return returnBookMatch != null && view != null && returnBookMatch.equals(view.matchId())
            && net.methanium.veiled.client.BookGameplayInput.eligible(returnTo);
    }
    public static void clear() { returnTo=null;returnOwner=null;returnBookMatch=null; }
    private static final class Pinned {
        static void open(Screen parent) {
            if (de.maxhenkel.voicechat.gui.onboarding.OnboardingManager.isOnboarding())
                de.maxhenkel.voicechat.gui.onboarding.OnboardingManager.startOnboarding(parent);
            else Minecraft.getInstance().gui.setScreen(net.methanium.veiled.client.screen.setup.room.RoomNavigation.roomChild(parent, new de.maxhenkel.voicechat.gui.VoiceChatScreen()));
        }
    }
    public static boolean permitted(Screen screen) { return screen != null && SCREENS.contains(screen.getClass().getName()); }
}
