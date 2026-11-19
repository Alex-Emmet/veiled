package net.methanium.veiled.game.mechanics.action;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess;
import net.methanium.veiled.game.mechanics.ability.target.SeatDirection;
import net.methanium.veiled.game.mechanics.ability.target.TargetLifeRequirement;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;

import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.player.GamePlayer;

/** Replacements use the original action's settlement point and the replacement's validated input. */
public final class ActionMutationCatalogue {
    private ActionMutationCatalogue() {}
    public record Mutation(AbilityInstance ability, AbilityTarget target, GameEvent event) {}
    public record MutationFact(java.util.UUID actor, String originalAbility, AbilityTarget originalTarget,
        String mutatedAbility, AbilityTarget mutatedTarget) implements net.methanium.veiled.game.history.HistoryFact {}

    public static Mutation mutate(GameSession session, GamePlayer actor, AbilityInstance original, AbilityTarget originalTarget, GameEvent event, int selectedRound) {
        if (original.nature() == AbilityNature.APPARENT) return new Mutation(original, originalTarget, event);
        boolean affected = actor.role().definition().id().equals("potential_man_burdener")
                && !session.statuses().hasFlag(actor, net.methanium.veiled.game.mechanics.status.StatusFlag.DUD_ABILITIES)
            || originalTarget.explicitPlayers().stream().map(session::player)
                .anyMatch(player -> player.alive() && player.role().definition().id().equals("potential_man_burdener")
                    && !session.statuses().hasFlag(player, net.methanium.veiled.game.mechanics.status.StatusFlag.DUD_ABILITIES));
        if (!affected) return new Mutation(original, originalTarget, event);
        int denominator = session.matchParameters().roleRules().get(net.methanium.veiled.config.role.CoreRoleRuleSettings.POTENTIAL_MUTATION_DENOMINATOR);
        if (session.random().betweenInclusive(1, denominator) != 1) return new Mutation(original, originalTarget, event);
        var candidates = candidates(session, actor, original, selectedRound, false);
        candidates.removeIf(candidate -> candidate.ability().definition().id().equals(original.definition().id()));
        return candidates.isEmpty() ? new Mutation(original, originalTarget, event) : session.random().choose(candidates);
    }

    public static List<Mutation> candidates(GameSession session, GamePlayer actor, AbilityInstance original,
            int selectedRound, boolean informationOnly) {
        var candidates = new ArrayList<Mutation>();
        if (original.nature() == AbilityNature.APPARENT) return candidates;
        var ids = session.possibleRoleIds().stream().map(session.content()::role).flatMap(role -> role.abilityIds().stream()).distinct().sorted().toList();
        for (String id : ids) {
            if (id.equals("spy_grimoire") || id.equals("heretic_name_role")) continue;
            var definition = session.content().ability(id);
            if (definition.trigger() != AbilityTrigger.ACTIVE_DAY && definition.trigger() != AbilityTrigger.ACTIVE_NIGHT
                    && definition.trigger() != AbilityTrigger.EACH_NIGHT) continue;
            if (informationOnly && (definition.dysfunctionPolicy() != DysfunctionPolicy.UNRELIABLE_INFORMATION
                    || id.equals("potential_man_info") || id.equals("provocateur_received_information"))) continue;
            if (definition.availabilityRule() == AbilityAvailability.NOT_FIRST_NIGHT && selectedRound == 0) continue;
            if (selectedRound == 0 && net.methanium.veiled.game.content.role.synergy.RoleCapabilities.abilityHas(id,
                    net.methanium.veiled.game.content.role.synergy.RoleCapability.REQUIRES_LATER_NIGHT)) continue;
            if (definition.availabilityRule() == AbilityAvailability.EVERY_SECOND_NIGHT && selectedRound % 2 != 1) continue;
            if (actor.effectiveTeam() != net.methanium.veiled.game.content.role.definition.Team.BAD
                    && net.methanium.veiled.game.content.role.synergy.RoleCapabilities.abilityHas(id,
                        net.methanium.veiled.game.content.role.synergy.RoleCapability.INSTIGATOR_NIGHT_KILL)) continue;
            var ability = new AbilityInstance(original.instanceId(), definition, original.roleGeneration());
            ability.setExecutionMode(original.executionMode());
            ability.memory().copyFrom(original.memory());
            if (definition.resolutionTiming() == ResolutionTiming.NIGHT_LOCK
                    && original.definition().resolutionTiming() != ResolutionTiming.NIGHT_LOCK) continue;
            GameEvent event = definition.trigger() == AbilityTrigger.EACH_NIGHT
                ? new GameEvent.NightStep(selectedRound, definition.resolutionStep()) : null;
            if (!new AbilityExecutor(session).canTrigger(actor, ability, event)) continue;
            if (event != null && !definition.eventRule().matches(session, actor, ability, event)) continue;
            var target = randomTarget(session, actor, ability);
            if (target != null) candidates.add(new Mutation(ability, target, event));
        }
        return candidates;
    }

    public static AbilityTarget randomTarget(GameSession session, GamePlayer actor, AbilityInstance ability) {
        var spec = ability.definition().effectiveTargetSpec(new TargetSpecContext(session, actor, ability));
        var players = session.playersBySeat().stream().filter(player -> spec.allowSelf() || !player.id().equals(actor.id()))
            .filter(player -> spec.life() == TargetLifeRequirement.ANY || player.alive() == (spec.life() == TargetLifeRequirement.LIVING))
            .map(GamePlayer::id).toList();
        var roles = session.possibleRoleIds().stream().sorted().toList();
        for (int attempt = 0; attempt < 12; attempt++) {
            int size = Math.min(spec.maximumPlayers(), players.size());
            if (size < spec.minimumPlayers()) return null;
            var selected = session.random().shuffled(players).subList(0, session.random().betweenInclusive(spec.minimumPlayers(), size));
            AbilityTarget target = switch (spec.kind()) {
                case NONE -> new AbilityTarget.NoTarget();
                case PLAYER -> selected.isEmpty() ? null : new AbilityTarget.PlayerTarget(selected.getFirst());
                case PLAYER_LIST -> new AbilityTarget.PlayerListTarget(selected);
                case PLAYER_ROLE_GUESS -> selected.isEmpty() || roles.isEmpty() ? null
                    : new AbilityTarget.PlayerRoleGuessTarget(selected.getFirst(), session.random().choose(roles));
                case PLAYER_DIRECTION -> selected.isEmpty() ? null : new AbilityTarget.PlayerDirectionTarget(selected.getFirst(),
                    session.random().choose(List.of(SeatDirection.CLOCKWISE, SeatDirection.COUNTERCLOCKWISE)));
                case ROLE -> roles.isEmpty() ? null : new AbilityTarget.RoleTarget(session.random().choose(roles));
                case GUESS_LIST -> new AbilityTarget.GuessListTarget(selected.stream()
                    .map(player -> new PlayerRoleGuess(player, session.random().choose(roles))).toList());
                case TEXT -> new AbilityTarget.TextTarget("potential");
            };
            if (target != null && AbilityTargetValidator.valid(session, actor, ability, spec, target)) return target;
        }
        return null;
    }
}
