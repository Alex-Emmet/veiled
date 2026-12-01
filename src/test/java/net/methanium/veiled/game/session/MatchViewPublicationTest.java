package net.methanium.veiled.game.session;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.EngineTestHost;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

import net.methanium.veiled.network.codec.gameplay.PlayerGameViewCodec;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import io.netty.buffer.Unpooled;

class MatchViewPublicationTest {
    @Test
    void delayedSelectionsClearsAndPassesPublishOnlyToTheActor() {
        var session = TestSessionFactory.createConfiguredRoles("assassin", "imp", "saint");
        var actor = session.players().getFirst();
        var ability = new AbilityInstance(AbilityRegistry.get("assassin_kill"));
        PlayerTestAccess.addAbility(actor, ability);
        SessionTestAccess.beginLaterNight(session, 0);
        var host = (EngineTestHost) session.host();
        host.publications.clear();
        host.allPublications = 0;
        var views = new PlayerViewService();
        assertTrue(views.build(session, actor.id()).abilities().getFirst().availableNow());
        var rejected = org.junit.jupiter.api.Assertions.assertThrows(
            net.methanium.veiled.game.session.error.GameRuleException.class,
            () -> session.selectAbility(actor.id(), ability.instanceId(), new AbilityTarget.NoTarget()));
        assertEquals("INVALID_TARGET", rejected.code());
        assertTrue(host.publications.isEmpty());
        session.selectAbility(actor.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(session.players().get(1).id()));
        assertNotNull(views.build(session, actor.id()).abilities().getFirst().selectedTarget());
        session.clearNightDecision(actor.id(), ability.instanceId());
        session.passAbility(actor.id(), ability.instanceId());
        assertEquals(List.of(actor.id(), actor.id(), actor.id()), host.publications);
        assertEquals(0, host.allPublications);
    }

    @Test
    void publicImmediateConsequencesCoalesceIntoOnePublication() {
        var session = TestSessionFactory.createConfiguredRoles("slayer", "imp", "saint");
        var actor = session.players().getFirst();
        PlayerTestAccess.addAbility(actor, new AbilityInstance(AbilityRegistry.get("slayer_shot")));
        SessionTestAccess.beginFreeDay(session, 0);
        var host = (EngineTestHost) session.host();
        host.publications.clear();
        host.allPublications = 0;
        session.selectAbility(actor.id(), actor.abilities().getFirst().instanceId(),
            new AbilityTarget.PlayerTarget(session.players().get(1).id()));
        assertFalse(session.players().get(1).alive());
        assertEquals(1, host.allPublications);
        assertTrue(host.publications.isEmpty());
    }

    @Test
    void splitSnapshotsRoundTripAndWaitForMatchingRevisions() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var viewer = session.players().getFirst();
        PlayerTestAccess.addAbility(viewer, new AbilityInstance(AbilityRegistry.get("monk_protect")));
        SessionTestAccess.beginLaterNight(session, 0);
        session.selectAbility(viewer.id(), viewer.abilities().getFirst().instanceId(),
            new AbilityTarget.PlayerTarget(session.players().get(1).id()));
        session.players().get(1).markDead();
        var service = new PlayerViewService();
        var shared = service.buildPublic(session, 10);
        var own = service.buildPrivate(session, viewer.id(), 11, shared);
        var other = service.buildPrivate(session, session.players().get(1).id(), 12, shared);
        assertTrue(shared.players().get(1).alive());
        assertFalse(other.combine(shared).players().get(1).alive());
        assertTrue(other.abilities().isEmpty());
        assertNotNull(own.abilities().getFirst().selectedTarget());
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            PlayerGameViewCodec.PUBLIC_CODEC.encode(buffer, shared);
            assertEquals(shared, PlayerGameViewCodec.PUBLIC_CODEC.decode(buffer));
            PlayerGameViewCodec.PRIVATE_CODEC.encode(buffer, own);
            assertEquals(own, PlayerGameViewCodec.PRIVATE_CODEC.decode(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally { buffer.release(); }
        var snapshots = new MatchSnapshots();
        assertNull(snapshots.receive(own, viewer.id()));
        assertEquals(own.combine(shared), snapshots.receive(shared));
        assertNull(snapshots.receive(own, viewer.id()));
        assertNull(snapshots.receive(other, viewer.id()));
        var newerShared = service.buildPublic(session, 13);
        assertNull(snapshots.receive(newerShared));
        var newerOwn = service.buildPrivate(session, viewer.id(), 14, newerShared);
        assertEquals(newerOwn.combine(newerShared), snapshots.receive(newerOwn, viewer.id()));
        snapshots.end(shared.matchId());
        assertNull(snapshots.receive(service.buildPublic(session, 20)));
    }

    @Test
    void clockSamplesReusePublicContentAndWaitForCurrentPrivateTiming() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var viewer = session.players().getFirst().id();
        SessionTestAccess.beginFreeDay(session, 100);
        var service = new PlayerViewService();
        var shared = service.buildPublic(session, 10);
        var snapshots = new MatchSnapshots();
        snapshots.receive(shared);
        snapshots.receive(service.buildPrivate(session, viewer, 11, shared), viewer);
        SessionTestAccess.beginFreeDay(session, 120);
        var fresh = service.buildPublic(session, 10);
        assertTrue(shared.sameContent(fresh));
        assertSame(shared.publicActions(), fresh.publicActions());
        var clock = new MatchClockView(fresh);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            var payload = new net.methanium.veiled.network.payload.match.MatchClockPayload(clock);
            net.methanium.veiled.network.payload.match.MatchClockPayload.CODEC.encode(buffer, payload);
            assertEquals(payload, net.methanium.veiled.network.payload.match.MatchClockPayload.CODEC.decode(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally { buffer.release(); }
        assertNull(snapshots.receive(clock));
        var own = service.buildPrivate(session, viewer, 12, fresh);
        assertEquals(own.combine(fresh), snapshots.receive(own, viewer));
        assertNull(snapshots.receive(new MatchClockView(shared)));
        assertNull(snapshots.receive(new MatchClockView(java.util.UUID.randomUUID(), 10, 140, 100, 100)));
        assertNull(snapshots.receive(new MatchClockView(shared.matchId(), 9, 140, 100, 100)));
        snapshots.end(shared.matchId());
        assertNull(snapshots.receive(clock));
    }
}
