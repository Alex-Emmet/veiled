package net.methanium.veiled.client.voice;

import de.maxhenkel.voicechat.gui.tooltips.MuteTooltipSupplier;
import de.maxhenkel.voicechat.voice.client.ClientManager;
import de.maxhenkel.voicechat.voice.client.KeyEvents;
import net.minecraft.client.input.KeyEvent;

/** Loaded only after the version gate in SvcClientUiAdapter. */
final class Svc263Controls {
    private Svc263Controls() {}
    static boolean canToggleMicrophone() { return ClientManager.getClient() != null && MuteTooltipSupplier.canMuteMic(); }
    static void toggleMicrophone() {
        if (!canToggleMicrophone()) return;
        var state = ClientManager.getPlayerStateManager();
        state.setMuted(!state.isMuted());
    }
    static boolean canToggleVoiceChat() { return ClientManager.getPlayerStateManager().canEnable(); }
    static void toggleVoiceChat() {
        var state = ClientManager.getPlayerStateManager();
        if (state.canEnable()) state.setDisabled(!state.isDisabled());
    }
    static boolean shortcut(KeyEvent event, net.minecraft.client.gui.screens.Screen parent) {
        if (KeyEvents.KEY_MUTE.matches(event)) { toggleMicrophone(); return true; }
        if (KeyEvents.KEY_DISABLE.matches(event)) { toggleVoiceChat(); return true; }
        if (KeyEvents.KEY_VOICE_CHAT.matches(event)) { SvcClientUiAdapter.open(parent); return true; }
        return false;
    }
    static boolean reservesTutorialInput(KeyEvent event) {
        return KeyEvents.KEY_PTT.matches(event) || matches(event);
    }

    static boolean reservesTutorialInput(net.minecraft.client.input.MouseButtonEvent event) {
        return KeyEvents.KEY_PTT.matchesMouse(event) || matches(event);
    }

    static boolean matches(KeyEvent event){return KeyEvents.KEY_MUTE.matches(event) || KeyEvents.KEY_DISABLE.matches(event) || KeyEvents.KEY_VOICE_CHAT.matches(event);}
    static boolean matches(net.minecraft.client.input.MouseButtonEvent event){return KeyEvents.KEY_MUTE.matchesMouse(event) || KeyEvents.KEY_DISABLE.matchesMouse(event) || KeyEvents.KEY_VOICE_CHAT.matchesMouse(event);}
    static boolean shortcut(net.minecraft.client.input.MouseButtonEvent event,net.minecraft.client.gui.screens.Screen parent){
        if(KeyEvents.KEY_MUTE.matchesMouse(event)){toggleMicrophone();return true;}
        if(KeyEvents.KEY_DISABLE.matchesMouse(event)){toggleVoiceChat();return true;}
        if(KeyEvents.KEY_VOICE_CHAT.matchesMouse(event)){SvcClientUiAdapter.open(parent);return true;}
        return false;
    }
    static net.minecraft.network.chat.Component talkKey(){return KeyEvents.KEY_PTT.getTranslatedKeyMessage();}
    static String activationMode(){return MuteTooltipSupplier.canMuteMic()?"VOICE":"PUSH_TO_TALK";}
}
