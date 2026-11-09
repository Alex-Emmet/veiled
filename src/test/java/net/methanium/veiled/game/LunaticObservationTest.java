package net.methanium.veiled.game;

import static net.methanium.veiled.game.ExpandedRoleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.ability.*;
import net.methanium.veiled.game.action.NightDecisionState;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.network.*;
import net.methanium.veiled.network.view.*;
import net.methanium.veiled.server.GameRuleException;

class LunaticObservationTest {
    private GameSession fixture() {
        var session = session("lunatic", "imp", "snake_charmer", "poisoner", "monk", "soldier", "chef");
        session.selectedRoles().presentLunatic(session.players().getFirst(), "imp");
        session.lunaticObservations().initialize();
        session.beginLaterNightForTesting(0);
        return session;
    }

    private void select(GameSession session, int actor, String ability, int target) {
        var player = session.players().get(actor);
        session.selectAbility(player.id(), ability(player, ability).instanceId(), target(session, target));
    }

    private PlayerGameView view(GameSession session, int actor) {
        return new PlayerViewService().build(session, session.players().get(actor).id());
    }

    private void assertMatrix(GameSession session) {
        var l1 = session.players().get(0).id();
        var d = session.players().get(1).id();
        var s = session.players().get(2).id();
        assertEquals(List.of(l1), view(session, 1).observedLunaticDecisions().stream().map(LunaticDecisionView::sourcePlayer).toList());
        assertEquals(List.of(d), view(session, 2).observedLunaticDecisions().stream().map(LunaticDecisionView::sourcePlayer).toList());
        assertEquals(Set.of(l1), Set.copyOf(view(session, 1).knownLunaticPlayers()));
        for (int actor : List.of(2, 3)) assertEquals(Set.of(l1, d), Set.copyOf(view(session, actor).knownLunaticPlayers()));
        for (int actor : List.of(0, 3, 4, 5, 6)) assertTrue(view(session, actor).observedLunaticDecisions().isEmpty());
        assertTrue(view(session, 0).knownLunaticPlayers().isEmpty());
        assertFalse(view(session, 1).knowledge().stream().anyMatch(entry -> entry.source().equals("lunatic_identity") && entry.subject().players().contains(d)));
        assertFalse(view(session, 2).knowledge().stream().anyMatch(entry -> entry.source().equals("lunatic_fake_kill") && entry.subject().players().contains(l1)));
        assertEquals("imp", view(session, 1).ownRole().id());
        assertEquals(Set.of(l1, session.players().get(3).id()), view(session, 0).badTeamMembers().stream()
            .map(BadTeamMemberView::playerId).collect(java.util.stream.Collectors.toSet()));
        assertNotEquals(s, d);
    }

    @Test void actualNightConversionKeepsDirectFeedsAndQueuesTheAcquiredAttackBehindProtection() {
        var session = fixture();
        var outgoing = session.players().get(1);
        var oldAbility = ability(outgoing, "imp_kill");
        var handle = view(session, 1).abilities().getFirst().instanceId();
        select(session, 0, "imp_kill", 4);
        select(session, 1, "imp_kill", 5);
        select(session, 2, "snake_charmer_choose", 1);
        select(session, 3, "poisoner_poison", 5);
        select(session, 4, "monk_protect", 6);
        session.forceCloseNightSelection();
        session.tick(1);
        session.tick(2);
        assertEquals("lunatic", outgoing.role().definition().id(), session.resolution().failure());
        assertMatrix(session);
        assertEquals(handle, view(session, 1).abilities().getFirst().instanceId());
        assertNotEquals(oldAbility.instanceId(), ClientActionHandles.forSession(session).require(session, outgoing.id(), session.round(), handle));
        assertEquals(AbilityNature.APPARENT, outgoing.abilities().getFirst().nature());
        assertEquals(3, session.ledger().abilityDecisionsInRound(session.round()).stream()
            .filter(record -> record.actor().equals(outgoing.id()) || record.actor().equals(session.players().getFirst().id())
                || record.actor().equals(session.players().get(2).id())).count());
        var prompt = session.prompts().pending().stream().filter(value -> value.player().equals(session.players().get(2).id())).findFirst().orElseThrow();
        session.answerPrompt(prompt.player(), prompt.promptId(), target(session, 6));
        assertTrue(session.players().get(6).alive());
        session.tick(3);
        assertTrue(session.players().get(6).alive(), "Acquired attack must share the protection batch");
        assertTrue(session.players().get(5).alive(), "Obsolete outgoing attack must not execute");
        for (int tick = 4; tick < 12 && session.phase() == MatchPhase.NIGHT_RESOLUTION; tick++) session.tick(tick);
        session.beginLaterNightForTesting(20);
        select(session, 0, "imp_kill", 4);
        select(session, 1, "imp_kill", 5);
        assertMatrix(session);
        var before = view(session, 2).observedLunaticDecisions();
        select(session, 0, "imp_kill", 6);
        assertEquals(before, view(session, 2).observedLunaticDecisions(), "No transitive forwarding");
    }

    @Test void changedInputRequiresANewConfirmationButIdenticalRetriesAndLockDoNot() {
        var session = fixture();
        select(session, 0, "imp_kill", 4);
        select(session, 1, "imp_kill", 5);
        var observer = session.players().get(1);
        long revision = session.nightResponses().confirmation(observer.id()).revision();
        session.nightResponses().confirm(observer.id(), session.round(), revision);
        select(session, 0, "imp_kill", 4);
        assertEquals(revision, session.nightResponses().confirmation(observer.id()).revision());
        assertTrue(session.nightResponses().ready(observer.id()));
        select(session, 0, "imp_kill", 6);
        assertFalse(session.nightResponses().ready(observer.id()));
        assertThrows(GameRuleException.class, () -> session.nightResponses().confirm(observer.id(), session.round(), revision));
        assertEquals(target(session, 5), session.actions().selectedTarget(observer.id(), ability(observer, "imp_kill").instanceId()));
        session.actions().forceResolveNightDecisions();
        session.nightResponses().forceConfirmAll("test");
        long finalRevision = session.nightResponses().confirmation(observer.id()).revision();
        session.actions().lockAllAndSnapshot();
        assertEquals(finalRevision, session.nightResponses().confirmation(observer.id()).revision());
        assertTrue(session.nightResponses().ready(observer.id()));
    }

    @Test void withheldDeadRecipientChoicesAreNotProjectedUntilExplicitRevivalCatchup() {
        var session = fixture();
        select(session, 0, "imp_kill", 4);
        var observer = session.players().get(1);
        observer.markDead();
        select(session, 0, "imp_kill", 6);
        assertEquals(target(session, 4), view(session, 1).observedLunaticDecisions().getFirst().target().toDomain());
        session.life().revive(observer.id());
        assertEquals(target(session, 6), view(session, 1).observedLunaticDecisions().getFirst().target().toDomain());
    }

    @Test void opaqueHandlesRejectOtherPlayersOldRoundsAndObservationIds() {
        var session = fixture();
        var source = session.players().getFirst();
        var handles = ClientActionHandles.forSession(session);
        var handle = view(session, 0).abilities().getFirst().instanceId();
        assertNotEquals(source.abilities().getFirst().instanceId(), handle);
        assertThrows(GameRuleException.class, () -> handles.require(session, session.players().get(1).id(), session.round(), handle));
        assertThrows(GameRuleException.class, () -> handles.require(session, source.id(), session.round() - 1, handle));
        select(session, 0, "imp_kill", 4);
        var observation = view(session, 1).observedLunaticDecisions().getFirst().observationId();
        assertThrows(GameRuleException.class, () -> handles.require(session, session.players().get(1).id(), session.round(), observation));
        assertEquals(handle, view(session, 0).abilities().getFirst().instanceId());
    }

    @Test void everyRegisteredInstigatorHasAnExplicitInertProfile() {
        var session = fixture();
        for (var role : session.content().roles().values()) {
            if (role.archetype() != RoleArchetype.INSTIGATOR) continue;
            assertTrue(net.methanium.veiled.game.role.apparent.ApparentRoleProfiles.supports(role.id()), role.id());
            var lunatic = session.players().getFirst();
            session.selectedRoles().presentLunatic(lunatic, role.id());
            for (var ability : lunatic.abilities()) assertEquals(AbilityNature.APPARENT, ability.nature());
        }
    }

    @Test void hydraHandoffReplacesOnlyTheHolderBallotAndUsesCollectiveValidation() {
        var session = session("snake_charmer", "hydra", "baron", "monk", "soldier", "chef");
        var holder = session.players().get(1);
        session.memory().set(net.methanium.veiled.game.core.CoreMemoryKeys.HYDRA_ACTIVE_HOLDER, holder.id());
        session.beginLaterNightForTesting(0);
        for (int actor : List.of(1, 2)) {
            var player = session.players().get(actor);
            var ballot = session.collectiveNightActions().viewsFor(player.id()).getFirst();
            session.selectAbility(player.id(), ballot.instanceId(), new AbilityTarget.PlayerListTarget(List.of(session.players().get(5).id())));
        }
        var oldHandle = view(session, 1).abilities().getFirst().instanceId();
        select(session, 0, "snake_charmer_choose", 1);
        select(session, 3, "monk_protect", 4);
        session.forceCloseNightSelection();
        session.tick(1);
        session.tick(2);
        assertEquals("lunatic", holder.role().definition().id(), session.resolution().failure());
        assertTrue(session.collectiveNightActions().viewsFor(holder.id()).isEmpty());
        assertEquals(oldHandle, view(session, 1).abilities().getFirst().instanceId());
        var prompt = session.prompts().pending().stream().findFirst().orElseThrow();
        assertEquals(net.methanium.veiled.game.prompt.PromptRoute.HYDRA_HOLDER_HANDOFF, prompt.route());
        assertThrows(GameRuleException.class, () -> session.answerPrompt(prompt.player(), prompt.promptId(), target(session, 5)));
        session.answerPrompt(prompt.player(), prompt.promptId(), new AbilityTarget.PlayerListTarget(List.of(session.players().get(5).id())));
        var after = session.collectiveNightActions().lockedHydra().orElseThrow();
        assertEquals(session.players().getFirst().id(), after.hydra());
        assertFalse(after.selections().containsKey(holder.id()));
        assertEquals(Set.of(session.players().get(5).id()), after.selections().get(session.players().get(2).id()));
        assertTrue(after.unanimous());
        assertTrue(session.players().get(5).alive());
        session.tick(3);
        assertFalse(session.players().get(5).alive());
    }

    @Test void apparentPoChargesOnlyAtCommitAndPreservesSelectedEmptyTargets() {
        var session = fixture();
        var lunatic = session.players().getFirst();
        session.selectedRoles().presentLunatic(lunatic, "po");
        var kill = ability(lunatic, "po_kill");
        session.selectAbility(lunatic.id(), kill.instanceId(), new AbilityTarget.PlayerListTarget(List.of()));
        assertEquals(0, view(session, 1).observedLunaticDecisions().getFirst().target().players().size());
        assertEquals(NightDecisionState.SELECTED, view(session, 1).observedLunaticDecisions().getFirst().state());
        assertTrue(view(session, 1).observedLunaticDecisions().getFirst().killBadgeTargets().isEmpty());
        assertEquals(-2, session.apparentRoles().state(lunatic.id()).poChargeRound);
        session.actions().forceResolveNightDecisions();
        session.nightResponses().forceConfirmAll("test");
        session.actions().lockAllAndSnapshot();
        assertEquals(session.round(), session.apparentRoles().state(lunatic.id()).poChargeRound);
        session.beginLaterNightForTesting(1);
        assertEquals(3, view(session, 0).abilities().getFirst().targetSpec().minimumPlayers());
        assertThrows(GameRuleException.class, () -> session.selectAbility(lunatic.id(), kill.instanceId(), new AbilityTarget.PlayerListTarget(List.of())));
        session.selectAbility(lunatic.id(), kill.instanceId(), new AbilityTarget.PlayerListTarget(List.of(
            session.players().get(4).id(), session.players().get(5).id(), session.players().get(6).id())));
        assertEquals(3, view(session, 1).observedLunaticDecisions().getFirst().killBadgeTargets().size());
        assertTrue(session.players().stream().allMatch(player -> player.alive()));
    }

    @Test void mergedNightQueuesOnlyOneCurrentRoundAcquiredAttack() {
        var session = session("snake_charmer", "imp", "ice_witch", "baron", "monk", "soldier", "chef");
        session.beginLaterNightForTesting(0);
        var witch = session.players().get(2);
        session.selectAbility(witch.id(), ability(witch, "ice_witch_defer").instanceId(), new AbilityTarget.NoTarget());
        select(session, 0, "snake_charmer_choose", 1);
        select(session, 1, "imp_kill", 5);
        select(session, 4, "monk_protect", 6);
        session.forceCloseNightSelection();
        session.tick(1);
        assertEquals(MatchPhase.MORNING, session.phase());
        assertEquals(2, session.round());
        session.beginInitialNightForTesting(2);
        select(session, 0, "snake_charmer_choose", 1);
        select(session, 1, "imp_kill", 5);
        select(session, 4, "monk_protect", 6);
        session.forceCloseNightSelection();
        for (int tick = 3; tick < 10 && !session.prompts().hasPending(); tick++) session.tick(tick);
        var prompt = session.prompts().pending().stream().findFirst().orElseThrow();
        session.answerPrompt(prompt.player(), prompt.promptId(), target(session, 6));
        assertTrue(session.players().get(6).alive());
        for (int tick = 10; tick < 25 && session.phase() == MatchPhase.NIGHT_RESOLUTION; tick++) session.tick(tick);
        assertNull(session.resolution().failure());
        assertTrue(session.players().get(5).alive());
        assertTrue(session.players().get(6).alive());
        assertEquals(1, session.ledger().lethalAttempts().stream()
            .filter(attempt -> attempt.actor().equals(session.players().getFirst().id())).count());
    }

    @Test void acquiringDevourerDoesNotReplayTheCompletedInformationModifierStage() {
        var session = session("snake_charmer", "devourer", "baron", "monk", "soldier", "chef");
        session.beginLaterNightForTesting(0);
        select(session, 0, "snake_charmer_choose", 1);
        select(session, 1, "devourer_devour", 4);
        select(session, 3, "monk_protect", 5);
        session.forceCloseNightSelection();
        session.tick(1);
        assertTrue(session.statuses().find(session.players().get(4), net.methanium.veiled.game.core.CoreStatuses.DEVOURED,
            session.players().get(1).id()).isPresent());
        session.tick(2);
        assertEquals("devourer", session.players().getFirst().role().definition().id());
        assertFalse(session.prompts().hasPending());
        assertNull(session.resolution().failure());
        assertTrue(session.players().stream().noneMatch(player -> session.statuses().find(player,
            net.methanium.veiled.game.core.CoreStatuses.DEVOURED, session.players().getFirst().id()).isPresent()));
    }
}
