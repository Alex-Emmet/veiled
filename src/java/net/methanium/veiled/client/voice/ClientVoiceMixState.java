package net.methanium.veiled.client.voice;

import java.util.UUID;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticVoiceMix;
import net.methanium.veiled.network.payload.spatial.VoiceMixPayload;

public final class ClientVoiceMixState {
    private record Accepted(VoiceMixPayload payload, long receivedNanos) {}
    private record Playback(UUID room, UUID match, double progress) {}
    private static volatile Playback playback;
    private static volatile Accepted accepted;
    private static volatile boolean terminal;
    private ClientVoiceMixState() {}

    public static void receive(VoiceMixPayload payload) {
        if (!current(payload)) return;
        var previous = accepted;
        if (previous != null && previous.payload().context().equals(payload.context())
                && previous.payload().contextSequence() == payload.contextSequence()
                && (payload.revision() <= previous.payload().revision()
                    || payload.listenerEpoch() < previous.payload().listenerEpoch())) return;
        if (previous != null && (payload.listenerEpoch() != previous.payload().listenerEpoch()
                || payload.speakers().entrySet().stream().anyMatch(entry -> {
                    var old = previous.payload().speakers().get(entry.getKey());
                    return old != null && old.epoch() != entry.getValue().epoch();
                }))) VeiledSpatialVoice.resetTerminalFilters();
        accepted = new Accepted(payload, System.nanoTime());
        terminal = true;
    }

    private static boolean current(VoiceMixPayload payload) {
        if (net.methanium.veiled.client.session.ClientMatchLifecycleState.leaving(payload.match())) return false;
        var room = ClientRoomState.view();
        if (room == null || !room.roomEpoch().equals(payload.room())
                || !ClientSpatialState.matches(payload.context(), payload.contextSequence())) return false;
        var participant = ClientGameState.view();
        if (participant != null && participant.matchId().equals(payload.match()) && participant.phase() == MatchPhase.GAME_END) return true;
        var observer = ClientAudienceState.view();
        return observer != null && observer.match().matchId().equals(payload.match()) && observer.match().phase() == MatchPhase.GAME_END;
    }

    public static void tick() {
        var next = accepted;
        if (next != null && !current(next.payload())) clear();
        var view = ClientGameState.view();
        var observer = ClientAudienceState.view();
        var lifecycle = net.methanium.veiled.client.session.ClientMatchLifecycleState.current();
        if (view != null && net.methanium.veiled.client.session.ClientMatchLifecycleState.leaving(view.matchId())
                || observer != null && net.methanium.veiled.client.session.ClientMatchLifecycleState.leaving(observer.match().matchId())) {
            clear();
            return;
        }
        terminal = view != null && view.phase() == MatchPhase.GAME_END
            || observer != null && observer.match().phase() == MatchPhase.GAME_END
            || lifecycle != null && lifecycle.lifecycle() == net.methanium.veiled.network.payload.match.MatchClientLifecycle.GAME_END
                && (view != null && lifecycle.matchId().equals(view.matchId())
                    || observer != null && lifecycle.matchId().equals(observer.match().matchId()));
    }

    public static void begin() { terminal = true; }

    public static boolean active() { return terminal; }

    private static Accepted currentMix() {
        var snapshot = accepted;
        return !terminal || snapshot == null || System.nanoTime() - snapshot.receivedNanos() > 250_000_000L
            ? null : snapshot;
    }

    public static AcousticVoiceMix mix(UUID speaker, float packetDistance) {
        var snapshot = currentMix();
        if (snapshot == null) return null;
        var entry = snapshot.payload().speakers().get(speaker);
        if (entry == null || !Float.isFinite(packetDistance) || packetDistance <= 0) return null;
        var mix = entry.mix();
        var clock = playback;
        double progress = clock != null && clock.room().equals(snapshot.payload().room()) && clock.match().equals(snapshot.payload().match())
            ? Math.max(mix.progress(), clock.progress()) : mix.progress();
        int limit = Math.min(mix.outerCost(), Math.max(1, (int) Math.floor(packetDistance)));
        return new AcousticVoiceMix(mix.sourceCost(), Math.min(mix.sourceLimit(), limit), mix.targetCost(),
            Math.min(mix.clearCost(), limit - 1), limit, mix.farLowPassAlpha(), progress);
    }

    public static net.minecraft.world.phys.Vec3 position(UUID speaker) {
        var snapshot = currentMix();
        var entry = snapshot == null ? null : snapshot.payload().speakers().get(speaker);
        return entry == null ? null : new net.minecraft.world.phys.Vec3(entry.x(), entry.y(), entry.z());
    }

    public static float playbackDistance(UUID speaker, float packetDistance) {
        var mix = mix(speaker, packetDistance);
        return mix == null ? packetDistance : Math.min(packetDistance, mix.outerCost());
    }

    public static void playback(UUID room, UUID match, double progress) {
        playback = new Playback(room, match, Math.clamp(progress, 0, 1));
    }

    public static void invalidate() { accepted = null; }

    public static void clear() { accepted = null; playback = null; terminal = false; }
}
