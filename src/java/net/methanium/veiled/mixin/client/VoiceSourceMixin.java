package net.methanium.veiled.mixin.client;

import net.methanium.veiled.voice.ClientVoiceEventBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "de.maxhenkel.voicechat.voice.client.speaker.ALSpeakerBase", remap = false)
public abstract class VoiceSourceMixin {
    @Shadow protected int source;

    @Inject(method = "closeSync", at = @At("HEAD"), remap = false)
    private void veiled$voiceSourceClosed(CallbackInfo ci) {
        if (source != 0) ClientVoiceEventBridge.sourceClosed(source);
    }
}
