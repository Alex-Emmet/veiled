package net.methanium.veiled.infrastructure.voice;

import java.util.Collection;
import java.util.UUID;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Decision;

// Scoped voice authorization over one captured routing directory; performs no world reads.
public final class ScopedVoicePolicy {
    public enum Source { PROXIMITY, GROUP, SPECTATOR, PLUGIN, UNKNOWN }
    public enum Reason { MISSING_ENDPOINT, MUTED, NON_TRANSMITTING, ROOM, NON_PROXIMITY, PROXIMITY }
    public record Result(Decision decision, Reason reason) {}

    private ScopedVoicePolicy() {}

    public static VoiceTelemetry.Decision microphone(Collection<SpatialVoiceSnapshot> frames, Object player) {
        for (var frame : frames) {
            var member = frame.endpoint(player);
            if (member == null) continue;
            if (frame.muted().contains(member.playerId())) return VoiceTelemetry.Decision.MICROPHONE_MUTED;
            if (!member.managed()) return VoiceTelemetry.Decision.MICROPHONE_ALLOWED;
            if (!member.mayTransmit()) return VoiceTelemetry.Decision.MICROPHONE_NON_TRANSMITTING;
            var contribution = frame.contributions().get(member.contextId());
            if (contribution == null || !contribution.current(member)) return VoiceTelemetry.Decision.MICROPHONE_NON_TRANSMITTING;
            // Capture stays open while acoustics rebuild; recipient delivery denies until the solve completes.
            var acoustics = contribution.acoustics();
            return !contribution.availableForVoice() || acoustics.pending(member.playerId(), AcousticListeningProfile.PARTICIPANT)
                    || acoustics.pending(member.playerId(), AcousticListeningProfile.OBSERVER)
                ? VoiceTelemetry.Decision.MICROPHONE_ALLOWED_PENDING_ACOUSTICS : VoiceTelemetry.Decision.MICROPHONE_ALLOWED;
        }
        return VoiceTelemetry.Decision.MICROPHONE_MISSING_ENDPOINT_DENY;
    }

    // Returns the managed candidate distance, zero for a missing endpoint, or null to leave unmanaged senders untouched.
    public static Float distance(Collection<SpatialVoiceSnapshot> frames, Object player) {
        for (var frame : frames) {
            var member = frame.endpoint(player);
            if (member != null) return member.managed() ? (float) frame.candidateDistance(member) : null;
        }
        return 0F;
    }

    public static Result delivery(Collection<SpatialVoiceSnapshot> frames, Object speaker, Object listener,
            Source source, UUID speakerGroup, UUID listenerGroup) {
        for (var frame : frames) {
            var from = frame.endpoint(speaker);
            var to = frame.endpoint(listener);
            if (from == null || to == null) continue;
            if (frame.muted().contains(from.playerId())) return new Result(Decision.DENY, Reason.MUTED);
            if (from.managed() && !from.mayTransmit() || to.managed() && to.status() != SpatialVoiceSnapshot.Status.ACTIVE)
                return new Result(Decision.DENY, Reason.NON_TRANSMITTING);
            var room = frame.room().route(from.playerId(), to.playerId(), source == Source.GROUP ? "group" : "other",
                speakerGroup, listenerGroup);
            if (room != RoomVoiceRoutingSnapshot.Decision.DELEGATE)
                return new Result(room == RoomVoiceRoutingSnapshot.Decision.ALLOW ? Decision.ALLOW : Decision.DENY, Reason.ROOM);
            if (source != Source.PROXIMITY)
                return new Result(from.managed() || to.managed() ? Decision.DENY : Decision.PASS_THROUGH, Reason.NON_PROXIMITY);
            return new Result(frame.proximity(speaker, listener), Reason.PROXIMITY);
        }
        return new Result(Decision.DENY, Reason.MISSING_ENDPOINT);
    }
}
