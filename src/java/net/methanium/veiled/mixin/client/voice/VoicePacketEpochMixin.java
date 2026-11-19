package net.methanium.veiled.mixin.client.voice;

import net.methanium.veiled.client.voice.VeiledSpatialVoice;
import net.methanium.veiled.client.voice.VoicePacketEpoch;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(targets = "de.maxhenkel.voicechat.voice.common.SoundPacket", remap = false)
abstract class VoicePacketEpochMixin implements VoicePacketEpoch {
    @Unique private final long veiled$epoch = VeiledSpatialVoice.playbackEpoch();

    @Override public long veiled$playbackEpoch() { return veiled$epoch; }
}
