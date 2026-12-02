package net.methanium.veiled.infrastructure.voice;

import java.util.UUID;
import net.methanium.veiled.infrastructure.voice.DeviceVoiceRouting.Snapshot;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Endpoint;

final class DeviceVoicePolicy {
    private DeviceVoicePolicy() {}

    static boolean eligible(SpatialVoiceSnapshot frame, Snapshot device, Endpoint member) {
        if (frame == null || member == null || !member.mayTransmit() || member.role() != SpatialVoiceSnapshot.Role.PARTICIPANT
                || !device.context().equals(member.contextId())
                || !Long.valueOf(member.epoch()).equals(device.memberEpochs().get(member.playerId()))) return false;

        var contribution = frame.contributions().get(device.context());
        var room = frame.room();
        return contribution != null && !contribution.terminalVoiceAllowed() && contribution.availableForVoice()
            && contribution.current(member) && (room.epoch() == null || !room.closing() && room.matchAssociated().contains(member.playerId()));
    }

    static boolean mayCapture(SpatialVoiceSnapshot frame, Snapshot device, Endpoint member) {
        return eligible(frame, device, member) && !frame.muted().contains(member.playerId());
    }

    static Endpoint member(SpatialVoiceSnapshot frame, UUID playerId) {
        if (frame == null) return null;
        for (var endpoint : frame.connections().values()) {
            if (endpoint.playerId().equals(playerId)) return endpoint;
        }
        return null;
    }
}
