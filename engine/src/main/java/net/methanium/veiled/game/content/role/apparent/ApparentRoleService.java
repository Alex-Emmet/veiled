package net.methanium.veiled.game.content.role.apparent;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.roles.state.HarbingerCommitments;
import net.methanium.veiled.game.content.core.roles.state.HostageOrders;

import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;

import net.methanium.veiled.game.content.core.roles.state.ScytheRoute;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.SeatDirection;

import java.util.*;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.random.RandomDomain;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.game.content.core.*;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;
import net.methanium.veiled.game.history.information.KnowledgeGrantRecord;

public final class ApparentRoleService {
    private final GameSession session;
    private final Map<UUID, ApparentRoleState> states = new HashMap<>();
    public ApparentRoleService(GameSession session) { this.session = session; }
    public ApparentRoleState state(UUID player) {
        var state = states.get(player);
        if (state == null) throw new IllegalStateException("Missing apparent state for " + player);
        return state;
    }
    public void install(UUID player, ApparentRoleState state) {
        state.perceivedInstigator = player;
        state.perceivedTeam.put(player, RoleArchetype.INSTIGATOR);
        states.put(player, state);
        refreshTeams();
    }

    public void refreshTeams() {
        // Real role changes do not rewrite the Lunatic's remembered team.
        for (var entry : states.entrySet()) {
            if (!session.selectedRoles().actual(entry.getKey(), "lunatic")) continue;
            for (var player : session.playersBySeat()) {
                if (PerceivedTeamPolicy.isRevealedAccomplice(player))
                    entry.getValue().perceivedTeam.putIfAbsent(player.id(), RoleArchetype.ACCOMPLICE);
            }
        }
    }

    public void onDeathsFinalized(List<DeathRecord> deaths) {
        var victims = deaths.stream().map(DeathRecord::victim).collect(java.util.stream.Collectors.toSet());
        for (var lunatic : session.playersBySeat()) {
            if (lunatic.role() == null || !session.selectedRoles().actual(lunatic.id(), "lunatic")) continue;
            var state = state(lunatic.id());
            if (!victims.contains(state.perceivedInstigator)) continue;
            var candidates = session.playersBySeat().stream().filter(GamePlayer::alive)
                .filter(player -> state.perceivedTeam.get(player.id()) == RoleArchetype.ACCOMPLICE).toList();
            if (candidates.isEmpty()) continue;
            var successor = session.random(RandomDomain.SETUP_INFORMATION).choose(candidates);
            state.perceivedInstigator = successor.id();
            state.perceivedTeam.put(successor.id(), RoleArchetype.INSTIGATOR);
            for (var recipient : session.playersBySeat()) {
                if (recipient.effectiveTeam() != Team.BAD) continue;
                var knowledge = new KnowledgeEntry(ObservationType.CUSTOM, InformationSubject.player(lunatic.id()),
                    InformationValue.player(successor.id()), "lunatic_succession", session.round(), session.phase());
                recipient.knowledge().add(knowledge);
                session.ledger().knowledgeGrant(session.factContext(), new KnowledgeGrantRecord(recipient.id(), "lunatic_succession", knowledge));
                session.views().publish(recipient.id());
            }
            session.views().publish(lunatic.id());
        }
    }

    public ApparentRoleState capture(GamePlayer player) {
        var state = new ApparentRoleState();
        state.perceivedLeader = HostageOrders.authorized(session, player);
        state.hostage = player.knowledge().entries().stream().filter(entry -> entry.source().equals("hostage_identity"))
            .map(entry -> entry.value().player()).filter(Objects::nonNull).findFirst().orElse(null);
        String role = player.role().definition().id();
        switch (role) {
            case "scythe" -> state.route = player.role().memory().get(CoreMemoryKeys.SCYTHE_ROUTE).orElse(null);
            case "plaguebearer" -> state.plagueStartRound = player.role().memory().getOrDefault(CoreMemoryKeys.PLAGUE_START_ROUND, 0);
            case "hunter" -> state.hunterTrophies = session.memory().getOrDefault(CoreMemoryKeys.HUNTER_TROPHIES, 0);
            case "hitman" -> session.memory().get(CoreMemoryKeys.HITMAN_CONTRACT)
                .ifPresent(contract -> state.completedContracts.addAll(contract.completedRoleIds()));
            case "po" -> player.abilities().stream().filter(ability -> ability.definition().id().equals("po_kill")).findFirst()
                .ifPresent(ability -> state.poChargeRound = ability.memory().getOrDefault(CoreMemoryKeys.PO_CHARGE_ROUND, -2));
            default -> { }
        }
        for (var target : session.playersBySeat()) {
            if (role.equals("plaguebearer") && session.statuses().find(target, CoreStatuses.PLAGUE_INFECTED, player.id()).isPresent()) state.infected.add(target.id());
            if (role.equals("devourer") && session.statuses().find(target, CoreStatuses.DEVOURED, player.id()).isPresent()) state.devoured.add(target.id());
            if (role.equals("adder") && target.statuses().stream().anyMatch(status -> status.definition().equals(CoreStatuses.POISONED)
                    && status.source().actor().equals(player.id()) && status.source().abilityId().equals("adder_poison")))
                state.poisoned.put(target.id(), session.round() - 1);
        }
        return state;
    }

    public void committed(GamePlayer actor, AbilityInstance ability, NightDecisionState decision, AbilityTarget target) {
        if (ability.nature() != AbilityNature.APPARENT || decision != NightDecisionState.SELECTED) return;
        var state = state(actor.id());
        switch (ability.definition().id()) {
            case "po_kill" -> state.poChargeRound = target instanceof AbilityTarget.PlayerListTarget list && list.players().isEmpty()
                ? session.round() : -2;
            case "scythe_anchor" -> {
                var direction = (AbilityTarget.PlayerDirectionTarget) target;
                state.route = new ScytheRoute(direction.playerId(), direction.direction());
            }
            case "plaguebearer_infect" -> state.infected.add(((AbilityTarget.PlayerTarget) target).playerId());
            case "devourer_devour" -> state.devoured.add(((AbilityTarget.PlayerTarget) target).playerId());
            case "adder_poison" -> state.poisoned.put(((AbilityTarget.PlayerTarget) target).playerId(), session.round());
            case "harbinger_mark" -> {
                state.harbingerTarget = ((AbilityTarget.PlayerTarget) target).playerId();
                state.harbingerRound = session.round();
            }
            default -> { }
        }
        // Hunter and Hitman never consult hidden target roles to fabricate successful progress.
    }

    public void beginNight() {
        for (var entry : states.entrySet()) {
            var player = session.player(entry.getKey());
            var state = entry.getValue();
            if (!session.selectedRoles().actual(player.id(), "lunatic") || state.route == null || session.round() == 0) continue;
            var cursor = session.player(state.route.cursor());
            var next = state.route.direction() == SeatDirection.CLOCKWISE ? session.seats().nextAlive(cursor) : session.seats().previousAlive(cursor);
            if (!next.id().equals(player.id())) state.route = new ScytheRoute(next.id(), state.route.direction());
        }
    }

    public boolean harbingerAttack(GamePlayer actor) {
        var state = state(actor.id());
        return state.perceivedLeader && (actor.role().apparentDefinition().id().equals("harbinger")
            ? state.harbingerRound == session.round() - 1 : HarbingerCommitments.attackMark(session).isPresent());
    }
}
