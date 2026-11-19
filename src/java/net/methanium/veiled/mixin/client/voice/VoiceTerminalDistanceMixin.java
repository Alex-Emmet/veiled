package net.methanium.veiled.mixin.client.voice;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = {"de.maxhenkel.voicechat.voice.client.speaker.MonoALSpeaker",
    "de.maxhenkel.voicechat.voice.client.speaker.FakeALSpeaker"}, remap = false)
abstract class VoiceTerminalDistanceMixin {
    @WrapOperation(method = "getVolume", at = @At(value = "INVOKE",
        target = "Lde/maxhenkel/voicechat/voice/client/PositionalAudioUtils;getDistanceVolume(FLnet/minecraft/world/phys/Vec3;)F"))
    private float veiled$terminalGain(float distance, Vec3 position, Operation<Float> original) {
        var channel = ((net.methanium.veiled.client.voice.VoiceSpeakerChannel) this).veiled$audioChannel();
        return net.methanium.veiled.client.voice.VeiledSpatialVoice.terminalChannel(channel)
            ? 1 : original.call(distance, position);
    }
}
