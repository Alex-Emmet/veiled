package net.methanium.veiled.mixin.client.voice;

import net.methanium.veiled.infrastructure.voice.ClientVoiceEventBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "de.maxhenkel.voicechat.voice.client.speaker.ALSpeakerBase", remap = false)
public abstract class VoiceSourceMixin implements net.methanium.veiled.client.voice.VoiceSpeakerChannel {
    @Shadow protected int source;
    @Shadow(remap = false) protected java.util.UUID audioChannelId;

    @Override public java.util.UUID veiled$audioChannel() { return audioChannelId; }

    @Inject(method = "closeSync", at = @At("HEAD"), remap = false)
    private void veiled$voiceSourceClosed(CallbackInfo ci) {
        if (source != 0) ClientVoiceEventBridge.sourceClosed(source, audioChannelId);
    }
}
