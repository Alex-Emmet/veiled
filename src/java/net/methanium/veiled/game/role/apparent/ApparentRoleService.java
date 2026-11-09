package net.methanium.veiled.game.role.apparent;

import java.util.*;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.*;
import net.methanium.veiled.game.action.NightDecisionState;
import net.methanium.veiled.game.core.*;
import net.methanium.veiled.game.player.GamePlayer;

public final class ApparentRoleService {
    private final GameSession session;
    private final Map<UUID, ApparentRoleState> states = new HashMap<>();
    public ApparentRoleService(GameSession session) { this.session = session; }
    public ApparentRoleState state(UUID player) {
        var state = states.get(player);
        if (state == null) throw new IllegalStateException("Missing apparent state for " + player);
        return state;
    }
    public void install(UUID player, ApparentRoleState state) { states.put(player, state); }

    public ApparentRoleState capture(GamePlayer player) {
        var state = new ApparentRoleState();
        state.perceivedLeader = CoreProposedCommitments.authorized(session, player);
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
            ? state.harbingerRound == session.round() - 1 : CoreProposedCommitments.attackMark(session).isPresent());
    }
}
