package net.methanium.veiled.server.spatial;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticVoiceSnapshot;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.*;
import net.methanium.veiled.infrastructure.voice.VeiledVoiceRouting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

final class VoiceRoutingRegistryTest {
    @AfterEach void clearBridge() { VeiledVoiceRouting.clear(); }
    @Test void contextsCoexistAndClosingOneLeavesItsMembersProtected() {
        var registry = new VoiceRoutingRegistry(() -> true);
        var lobby = SpatialContextId.create(); var match = SpatialContextId.create();
        var lobbyLease = registry.open(lobby); var matchLease = registry.open(match);
        Object a = new Object(), b = new Object(), c = new Object(), d = new Object();
        UUID aid = UUID.randomUUID(), bid = UUID.randomUUID(), cid = UUID.randomUUID(), did = UUID.randomUUID();
        long ae = registry.attach(a, aid, lobby, Status.ACTIVE, Role.PARTICIPANT), be = registry.attach(b, bid, lobby, Status.ACTIVE, Role.PARTICIPANT);
        long ce = registry.attach(c, cid, match, Status.ACTIVE, Role.PARTICIPANT), de = registry.attach(d, did, match, Status.ACTIVE, Role.PARTICIPANT);
        lobbyLease.sink().replace(new AcousticVoiceSnapshot(Set.of(aid, bid), Map.of(aid, Set.of(bid))), Map.of(aid, ae, bid, be));
        matchLease.sink().replace(new AcousticVoiceSnapshot(Set.of(cid, did), Map.of(cid, Set.of(did))), Map.of(cid, ce, did, de));
        assertEquals(Decision.ALLOW, registry.snapshot().proximity(a, b));
        assertEquals(Decision.ALLOW, registry.snapshot().proximity(c, d));
        assertEquals(Decision.DENY, registry.snapshot().proximity(a, d));
        lobbyLease.close();
        assertEquals(Decision.DENY, registry.snapshot().proximity(a, b));
        assertTrue(registry.snapshot().endpoint(a).managed());
        assertEquals(Decision.ALLOW, registry.snapshot().proximity(c, d));
        registry.open(lobby);
        var before = registry.snapshot();
        lobbyLease.sink().replace(AcousticVoiceSnapshot.empty(), Map.of()); lobbyLease.close();
        assertEquals(before, registry.snapshot());
        registry.close();
    }
    @Test void reentryAndReconnectRejectOldEpochsAndOldConnectionObjects() {
        var registry = new VoiceRoutingRegistry(() -> true); var context = SpatialContextId.create();
        var lease = registry.open(context);
        Object speaker = new Object(), listener = new Object(); var a = UUID.randomUUID(); var b = UUID.randomUUID();
        long ae = registry.attach(speaker, a, context, Status.ACTIVE, Role.PARTICIPANT), be = registry.attach(listener, b, context, Status.ACTIVE, Role.PARTICIPANT);
        var snapshot = new AcousticVoiceSnapshot(Set.of(a, b), Map.of(a, Set.of(b)));
        lease.sink().replace(snapshot, Map.of(a, ae, b, be));
        assertEquals(Decision.ALLOW, registry.snapshot().proximity(speaker, listener));
        long current = registry.attach(speaker, a, context, Status.ACTIVE, Role.PARTICIPANT);
        assertEquals(Decision.DENY, registry.snapshot().proximity(speaker, listener));
        lease.sink().replace(snapshot, Map.of(a, current, b, be));
        assertEquals(Decision.ALLOW, registry.snapshot().proximity(speaker, listener));
        var reconnected = new Object(); current = registry.attach(reconnected, a, context, Status.ACTIVE, Role.PARTICIPANT);
        lease.sink().replace(snapshot, Map.of(a, current, b, be));
        assertEquals(Decision.DENY, registry.snapshot().proximity(speaker, listener));
        assertEquals(Decision.ALLOW, registry.snapshot().proximity(reconnected, listener));
        assertEquals(Decision.DENY, registry.snapshot().proximity(null, listener));
        registry.close();
    }
    @Test void observersPendingSearchAndModerationCannotTransmit() {
        var registry = new VoiceRoutingRegistry(() -> true); var context = SpatialContextId.create(); var lease = registry.open(context);
        var a = UUID.randomUUID(); var b = UUID.randomUUID(); var speaker = new Object(); var listener = new Object();
        long ae = registry.attach(speaker, a, context, Status.ACTIVE, Role.OBSERVER), be = registry.attach(listener, b, context, Status.ACTIVE, Role.PARTICIPANT);
        lease.sink().replace(new AcousticVoiceSnapshot(Set.of(a, b), Map.of(a, Set.of(b))), Map.of(a, ae, b, be));
        assertEquals(Decision.DENY, registry.snapshot().proximity(speaker, listener));
        ae = registry.attach(speaker, a, context, Status.ACTIVE, Role.PARTICIPANT);
        lease.sink().replace(new AcousticVoiceSnapshot(Set.of(a, b), Map.of(a, Set.of(b)), Set.of(new net.methanium.veiled.infrastructure.acoustic.runtime.AcousticSourceProfile(a, net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.PARTICIPANT))), Map.of(a, ae, b, be));
        assertEquals(Decision.DENY, registry.snapshot().proximity(speaker, listener));
        lease.sink().replace(new AcousticVoiceSnapshot(Set.of(a, b), Map.of(a, Set.of(b))), Map.of(a, ae, b, be));
        registry.mute(Set.of(a));
        assertEquals(Decision.DENY, registry.snapshot().proximity(speaker, listener));
        registry.close();
    }
    @Test void observerSpeechUsesDirectedRolesAndProfileReadiness() {
        var registry = new VoiceRoutingRegistry(() -> true);
        var context = SpatialContextId.create();
        var lease = registry.open(context);
        var source = new Object(); var participant = new Object(); var observer = new Object(); var admin = new Object();
        var sid = UUID.randomUUID(); var pid = UUID.randomUUID(); var oid = UUID.randomUUID(); var aid = UUID.randomUUID();
        long se = registry.attach(source, sid, context, Status.ACTIVE, Role.OBSERVER);
        long pe = registry.attach(participant, pid, context, Status.ACTIVE, Role.PARTICIPANT);
        long oe = registry.attach(observer, oid, context, Status.ACTIVE, Role.OBSERVER);
        long ae = registry.attach(admin, aid, context, Status.ACTIVE, Role.ADMINISTRATOR);
        lease.sink().replace(new AcousticVoiceSnapshot(Set.of(pid), Map.of(sid, Set.of(pid, oid, aid))),
            Map.of(sid, se, pid, pe, oid, oe, aid, ae));
        assertEquals(Decision.DENY, registry.snapshot().proximity(source, participant));
        assertEquals(Decision.ALLOW, registry.snapshot().proximity(source, observer));
        assertEquals(Decision.ALLOW, registry.snapshot().proximity(source, admin));
        assertEquals(50, registry.snapshot().candidateDistance(registry.snapshot().endpoint(source)));
        registry.mute(Set.of(sid));
        assertEquals(Decision.DENY, registry.snapshot().proximity(source, observer));
        registry.close();
    }
    @Test void pendingListenerProfilesAreIndependent() {
        var registry = new VoiceRoutingRegistry(() -> true);
        var context = SpatialContextId.create(); var lease = registry.open(context);
        var source = new Object(); var participant = new Object(); var observer = new Object();
        var sid = UUID.randomUUID(); var pid = UUID.randomUUID(); var oid = UUID.randomUUID();
        long se = registry.attach(source, sid, context, Status.ACTIVE, Role.PARTICIPANT);
        long pe = registry.attach(participant, pid, context, Status.ACTIVE, Role.PARTICIPANT);
        long oe = registry.attach(observer, oid, context, Status.ACTIVE, Role.OBSERVER);
        var epochs = Map.of(sid, se, pid, pe, oid, oe);
        var participantPending = new net.methanium.veiled.infrastructure.acoustic.runtime.AcousticSourceProfile(sid,
            net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.PARTICIPANT);
        var observerPending = new net.methanium.veiled.infrastructure.acoustic.runtime.AcousticSourceProfile(sid,
            net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.OBSERVER);
        lease.sink().replace(new AcousticVoiceSnapshot(Set.of(sid, pid), Map.of(sid, Set.of(pid)), Set.of(observerPending)), epochs);
        assertEquals(Decision.ALLOW, registry.snapshot().proximity(source, participant));
        assertEquals(Decision.DENY, registry.snapshot().proximity(source, observer));
        lease.sink().replace(new AcousticVoiceSnapshot(Set.of(sid, pid), Map.of(sid, Set.of(oid)), Set.of(participantPending)), epochs);
        assertEquals(Decision.DENY, registry.snapshot().proximity(source, participant));
        assertEquals(Decision.ALLOW, registry.snapshot().proximity(source, observer));
        registry.close();
    }
    @Test void oldServerShutdownDoesNotRemoveNewServer() {
        var old = new VoiceRoutingRegistry(() -> true); var next = new VoiceRoutingRegistry(() -> true);
        old.open(SpatialContextId.create()); next.open(SpatialContextId.create());
        var id = next.snapshot().serverId(); var published = VeiledVoiceRouting.servers().get(id);
        old.close();
        assertSame(published, VeiledVoiceRouting.servers().get(id));
        next.close();
    }
    @Test void offThreadMutationIsRejected() {
        var registry = new VoiceRoutingRegistry(() -> false);
        assertThrows(IllegalStateException.class, () -> registry.open(SpatialContextId.create()));
    }
}
