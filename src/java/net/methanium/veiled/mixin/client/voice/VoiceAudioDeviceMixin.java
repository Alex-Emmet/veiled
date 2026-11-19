package net.methanium.veiled.mixin.client.voice;

import net.methanium.veiled.infrastructure.voice.ClientVoiceEventBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The public SVC API has no audio-device lifecycle event in 2.6.24. */
@Mixin(targets = "de.maxhenkel.voicechat.voice.client.SoundManager", remap = false)
public abstract class VoiceAudioDeviceMixin {
    @Inject(method = "close", at = @At("RETURN"), remap = false)
    private void veiled$voiceDeviceClosed(CallbackInfo ci) { ClientVoiceEventBridge.audioReset(); }
}
