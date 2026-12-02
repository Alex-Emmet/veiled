package net.methanium.veiled.mixin.client.voice;

import de.maxhenkel.voicechat.voice.common.GroupSoundPacket;
import de.maxhenkel.voicechat.voice.common.SoundPacket;
import net.methanium.veiled.client.voice.RadioVoiceFilter;
import net.methanium.veiled.infrastructure.voice.RadioVoiceMetadata;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "de.maxhenkel.voicechat.voice.client.AudioChannel", remap = false)
abstract class VoiceRadioTuningMixin {
    @Unique private RadioVoiceFilter veiled$radioFilter;

    @Inject(method = "writeToSpeaker", at = @At("HEAD"))
    private void veiled$processRadio(SoundPacket<?> packet, short[] audio, CallbackInfo callback) {
        if (!(packet instanceof GroupSoundPacket) || packet.isFromClientAudioChannel()) return;
        var stream = packet.getChannelId();
        int clarity = RadioVoiceMetadata.clarity(stream, packet.getSender());
        if (clarity == 0) return;

        if (veiled$radioFilter == null) veiled$radioFilter = new RadioVoiceFilter(stream.hashCode());
        veiled$radioFilter.apply(audio, clarity);
    }
}
