package net.methanium.veiled.mixin.client.voice;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import de.maxhenkel.voicechat.voice.common.LocationSoundPacket;
import de.maxhenkel.voicechat.voice.common.PlayerSoundPacket;
import net.methanium.veiled.infrastructure.voice.ClientVoiceListeningState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import java.util.UUID;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "de.maxhenkel.voicechat.voice.client.AudioChannel", remap = false)
abstract class VoicePlaybackDistanceMixin {
    @Shadow @org.spongepowered.asm.mixin.Final private UUID uuid;

    // Terminal voice keeps its authenticated speaker without revealing an observer avatar to participants.
    @WrapMethod(method = "writeToSpeaker")
    private void veiled$terminalPosition(de.maxhenkel.voicechat.voice.common.SoundPacket<?> packet,
            short[] samples, Operation<Void> original) {
        if (((net.methanium.veiled.client.voice.VoicePacketEpoch) packet).veiled$playbackEpoch()
                != net.methanium.veiled.client.voice.VeiledSpatialVoice.playbackEpoch()) return;
        if (!(packet instanceof PlayerSoundPacket player) || !net.methanium.veiled.client.voice.ClientVoiceMixState.active()) {
            original.call(packet, samples);
            return;
        }
        var position = net.methanium.veiled.client.voice.ClientVoiceMixState.position(player.getSender());
        if (position == null) {
            original.call(packet, samples);
            return;
        }
        net.methanium.veiled.client.voice.VeiledSpatialVoice.terminalChannel(packet.getChannelId(), player.getSender(), player.getDistance());
        original.call(new LocationSoundPacket(packet.getChannelId(), player.getSender(), position, packet.getData(),
            packet.getSequenceNumber(), player.getDistance(), packet.getCategory()), samples);
    }

    @WrapOperation(method = "writeToSpeaker", at = @At(value = "INVOKE",
        target = "Lde/maxhenkel/voicechat/integration/freecam/FreecamUtil;getDistanceVolume(Lde/maxhenkel/voicechat/voice/client/camera/CameraState;FLnet/minecraft/world/phys/Vec3;)F"))
    private float veiled$terminalDistance(de.maxhenkel.voicechat.voice.client.camera.CameraState camera,
            float distance, net.minecraft.world.phys.Vec3 source, Operation<Float> original) {
        return net.methanium.veiled.client.voice.VeiledSpatialVoice.terminalChannel(uuid) ? 1 : original.call(camera, distance, source);
    }

    @WrapOperation(method = "writeToSpeaker", at = @At(value = "INVOKE",
        target = "Lde/maxhenkel/voicechat/voice/common/PlayerSoundPacket;getDistance()F"))
    private float veiled$entityDistance(PlayerSoundPacket packet, Operation<Float> original) {
        return net.methanium.veiled.client.voice.ClientVoiceMixState.active()
            ? net.methanium.veiled.client.voice.ClientVoiceMixState.playbackDistance(packet.getSender(), original.call(packet))
            : ClientVoiceListeningState.playbackDistance(original.call(packet));
    }

    @WrapOperation(method = "writeToSpeaker", at = @At(value = "INVOKE",
        target = "Lde/maxhenkel/voicechat/voice/common/LocationSoundPacket;getDistance()F"))
    private float veiled$locationDistance(LocationSoundPacket packet, Operation<Float> original) {
        return net.methanium.veiled.client.voice.VeiledSpatialVoice.terminalChannel(uuid)
            ? original.call(packet) : ClientVoiceListeningState.playbackDistance(original.call(packet));
    }
}
