package net.methanium.veiled.client.voice;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.infrastructure.voice.ClientVoiceStatusBridge;

public final class RoomVoiceFooter {
    private final Button microphone,voice;
    private RoomVoiceFooter(Button microphone,Button voice) {this.microphone=microphone;this.voice=voice;}
    public void tick(){
        var state=ClientVoiceStatusBridge.local();
        microphone.active=SvcClientUiAdapter.canToggleMicrophone();
        boolean pushToTalk=SvcClientUiAdapter.activationMode().equals("PUSH_TO_TALK");
        microphone.setMessage(Component.translatable(pushToTalk?"screen.veiled.voice.push_to_talk":state.muted()?"screen.veiled.voice.unmute":"screen.veiled.voice.mute"));
        microphone.setTooltip(Tooltip.create(pushToTalk?Component.translatable("screen.veiled.voice.ptt_binding",SvcClientUiAdapter.talkKey())
            :Component.translatable(microphone.active?"screen.veiled.voice.microphone_help":"screen.veiled.voice.unavailable")));
        voice.active=SvcClientUiAdapter.canToggleVoiceChat();
        voice.setMessage(Component.translatable(state.disabled()?"screen.veiled.voice.enable":"screen.veiled.voice.disable"));
        voice.setTooltip(voice.active?null:Tooltip.create(Component.translatable("screen.veiled.voice.unavailable")));
    }
    public static RoomVoiceFooter add(Screen screen, int width, int y, java.util.function.Consumer<Button> add) {
        int w=Math.max(1,Math.min(140,(width-16)/3)),x=(width-w*3)/2;
        var state=ClientVoiceStatusBridge.local();
        var microphone=Button.builder(Component.translatable(SvcClientUiAdapter.canToggleMicrophone()
            ? state.muted()?"screen.veiled.voice.unmute":"screen.veiled.voice.mute":"screen.veiled.voice.push_to_talk"),b -> SvcClientUiAdapter.toggleMicrophone())
            .bounds(x,y,w,20).build();
        microphone.active=SvcClientUiAdapter.canToggleMicrophone();
        microphone.setTooltip(Tooltip.create(Component.translatable(microphone.active
            ? "screen.veiled.voice.microphone_help" : SvcClientUiAdapter.supported()?"screen.veiled.voice.ptt_help":"screen.veiled.voice.unavailable")));
        add.accept(microphone);
        var voice=Button.builder(Component.translatable(state.disabled()?"screen.veiled.voice.enable":"screen.veiled.voice.disable"),b -> SvcClientUiAdapter.toggleVoiceChat())
            .bounds(x+w,y,w,20).build();
        voice.active=SvcClientUiAdapter.canToggleVoiceChat();
        if(!voice.active)voice.setTooltip(Tooltip.create(Component.translatable("screen.veiled.voice.unavailable")));
        add.accept(voice);
        var settings=Button.builder(Component.translatable("screen.veiled.room.voice_controls"),b -> SvcClientUiAdapter.open(screen)).bounds(x+w*2,y,w,20).build();
        settings.active=SvcClientUiAdapter.supported();
        add.accept(settings);
        var footer=new RoomVoiceFooter(microphone,voice);footer.tick();return footer;
    }
}
