package net.methanium.veiled.server.chat;

import static org.junit.jupiter.api.Assertions.*;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticVoiceSnapshot;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Endpoint;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Role;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Status;
import net.methanium.veiled.spatial.SpatialContextId;

final class ChatSpatialAudienceTest {
    @Test void moderatorMicrophoneMuteDoesNotChangeTextAudience() {
        var fixture = fixture(true, false);
        assertTrue(ChatSpatialAudience.mayHear(fixture.snapshot(), fixture.speaker(), fixture.listener()));
        assertEquals(SpatialVoiceSnapshot.Decision.DENY,
            fixture.snapshot().proximity(fixture.speaker(), fixture.listener()));
    }

    @Test void anotherPendingProfileDoesNotHideACompletedPair() {
        var fixture = fixture(false, true);
        assertTrue(ChatSpatialAudience.mayHear(fixture.snapshot(), fixture.speaker(), fixture.listener()));
    }

    @Test void bothMembershipEpochsMustMatchTheContribution() {
        var fixture = fixture(false, false);
        var snapshot = fixture.snapshot();
        var from = snapshot.endpoint(fixture.speaker());
        var to = snapshot.endpoint(fixture.listener());
        for (var epochs : java.util.List.of(Map.of(from.playerId(), 9L, to.playerId(), to.epoch()),
                Map.of(from.playerId(), from.epoch(), to.playerId(), 9L))) {
            var contribution = snapshot.contributions().get(from.contextId());
            var stale = new SpatialVoiceSnapshot(snapshot.serverId(), snapshot.connections(),
                Map.of(from.contextId(), new SpatialVoiceSnapshot.Contribution(contribution.acoustics(), epochs)), Set.of());
            assertFalse(ChatSpatialAudience.mayHear(stale, fixture.speaker(), fixture.listener()));
        }
    }

    @Test void aNewConnectionCannotUseTheOldConnectionsRoute() {
        var fixture = fixture(false, false);
        assertFalse(ChatSpatialAudience.mayHear(fixture.snapshot(), new Object(), fixture.listener()));
        assertFalse(ChatSpatialAudience.mayHear(fixture.snapshot(), fixture.speaker(), new Object()));
    }

    @Test void inactiveAndDifferentContextEndpointsAreRejected() {
        var fixture = fixture(false, false);
        var from = fixture.snapshot().endpoint(fixture.speaker());
        var to = fixture.snapshot().endpoint(fixture.listener());
        assertFalse(ChatSpatialAudience.mayHear(replace(fixture, fixture.speaker(), new Endpoint(from.playerId(),
            from.connectionId(), from.contextId(), from.epoch(), Status.PENDING, from.role())), fixture.speaker(), fixture.listener()));
        assertFalse(ChatSpatialAudience.mayHear(replace(fixture, fixture.listener(), new Endpoint(to.playerId(),
            to.connectionId(), to.contextId(), to.epoch(), Status.TRANSITIONING, to.role())), fixture.speaker(), fixture.listener()));
        assertFalse(ChatSpatialAudience.mayHear(replace(fixture, fixture.listener(), new Endpoint(to.playerId(),
            to.connectionId(), SpatialContextId.create(), to.epoch(), Status.ACTIVE, to.role())), fixture.speaker(), fixture.listener()));
    }

    @Test void aReleasedContributionCannotAuthorizeText() {
        var fixture = fixture(false, false);
        var released = new SpatialVoiceSnapshot(fixture.snapshot().serverId(), fixture.snapshot().connections(), Map.of(), Set.of());
        assertFalse(ChatSpatialAudience.mayHear(released, fixture.speaker(), fixture.listener()));
    }

    private record Fixture(Object speaker, Object listener, SpatialVoiceSnapshot snapshot) {}

    private static Fixture fixture(boolean muted, boolean pending) {
        Object speaker = new Object(), listener = new Object();
        UUID from = UUID.randomUUID(), to = UUID.randomUUID();
        var context = SpatialContextId.create();
        var acoustic = new AcousticVoiceSnapshot(Set.of(from, to), Map.of(from, Set.of(to)), pending ? Set.of(new net.methanium.veiled.infrastructure.acoustic.runtime.AcousticSourceProfile(from, net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.PARTICIPANT)) : Set.of());
        var snapshot = new SpatialVoiceSnapshot(UUID.randomUUID(), Map.of(
            speaker, new Endpoint(from, UUID.randomUUID(), context, 1, Status.ACTIVE, Role.PARTICIPANT),
            listener, new Endpoint(to, UUID.randomUUID(), context, 2, Status.ACTIVE, Role.OBSERVER)),
            Map.of(context, new SpatialVoiceSnapshot.Contribution(acoustic, Map.of(from, 1L, to, 2L))),
            muted ? Set.of(from) : Set.of());
        return new Fixture(speaker, listener, snapshot);
    }

    private static SpatialVoiceSnapshot replace(Fixture fixture, Object connection, Endpoint endpoint) {
        var original = fixture.snapshot();
        var connections = new IdentityHashMap<>(original.connections());
        connections.put(connection, endpoint);
        return new SpatialVoiceSnapshot(original.serverId(), connections, original.contributions(), original.muted());
    }
}
