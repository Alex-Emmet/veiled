package net.methanium.veiled.game.knowledge.information.domain;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.publicmodel.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;

/** Counts selections in joint role worlds, without consulting private action decisions. */
public final class PublicNightActionDomains {
    private PublicNightActionDomains() {}

    public static InformationDomain chambermaid(UUID observer, List<UUID> targets) {
        return (session, request) -> chambermaid(observer, targets, session.round()).candidates(session, request);
    }

    public static InformationDomain chambermaid(UUID observer, List<UUID> targets, int selectedRound) {
        return (session, request) -> {
            var counts = new java.util.TreeSet<Integer>();
            for (int mask = 0; mask < 1 << targets.size(); mask++) {
                if (possible(session, observer, targets, selectedRound, mask, 0, new java.util.ArrayList<>()))
                    counts.add(Integer.bitCount(mask));
            }
            return counts.stream().map(InformationValue::integer).toList();
        };
    }

    private static boolean possible(GameSession session, UUID observer, List<UUID> targets, int selectedRound, int mask,
            int index, List<java.util.function.Consumer<PublicWorldQuery>> constraints) {
        if (index == targets.size()) {
            var world = new PublicWorldQuery(session, observer);
            constraints.forEach(constraint -> constraint.accept(world));
            return world.possible();
        }
        UUID target = targets.get(index);
        boolean selected = (mask & 1 << index) != 0;
        constraints.add(world -> world.roleBeforeNight(target, selectedRound, role -> !role.abilityIds().contains("godfather_kill")
            && selectionPossible(session, target, role, selected, selectedRound)));
        boolean possible = possible(session, observer, targets, selectedRound, mask, index + 1, constraints);
        constraints.removeLast();
        if (possible) return true;
        if (selected && selectedRound > 0) {
            var living = session.playersBySeat().stream()
                .filter(player -> PublicInformationDomains.aliveBeforeNight(session, player.id(), selectedRound))
                .map(net.methanium.veiled.game.participant.player.GamePlayer::id).toList();
            constraints.add(world -> world.roleBeforeNight(target, selectedRound,
                role -> role.id().equals("hydra") || role.archetype() == RoleArchetype.ACCOMPLICE)
                .somePlayerBeforeNight(living, selectedRound, role -> role.id().equals("hydra")));
            possible = possible(session, observer, targets, selectedRound, mask, index + 1, constraints);
            constraints.removeLast();
            if (possible) return true;
        }
        if (selected && selectedRound > 0) {
            constraints.add(world -> {
                world.roleBeforeNight(target, selectedRound, role -> role.id().equals("hydra")
                    || role.archetype() == RoleArchetype.ACCOMPLICE);
                world.somePlayerBeforeNight(session.playersBySeat().stream()
                    .filter(player -> PublicInformationDomains.aliveBeforeNight(session, player.id(), selectedRound))
                    .map(player -> player.id()).toList(), selectedRound, role -> role.id().equals("hydra"));
            });
            possible = possible(session, observer, targets, selectedRound, mask, index + 1, constraints);
            constraints.removeLast();
            if (possible) return true;
        }
        var deaths = session.ledger().deathsToday(selectedRound).stream()
            .filter(death -> death.phase() != net.methanium.veiled.game.session.state.MatchPhase.NIGHT_RESOLUTION)
            .map(net.methanium.veiled.game.mechanics.death.model.DeathRecord::victim).toList();
        if (selected && (selectedRound == 0 || deaths.isEmpty())) return false;
        constraints.add(world -> {
            world.roleBeforeNight(target, selectedRound, role -> role.abilityIds().contains("godfather_kill"));
            if (selected) world.somePlayerBeforeNight(deaths, selectedRound, role -> role.archetype() == RoleArchetype.BURDENER);
            else if (selectedRound > 0) deaths.forEach(player -> world.roleBeforeNight(player, selectedRound,
                role -> role.archetype() != RoleArchetype.BURDENER));
        });
        possible = possible(session, observer, targets, selectedRound, mask, index + 1, constraints);
        constraints.removeLast();
        return possible;
    }

    private static boolean selectionPossible(GameSession session, UUID player, RoleDefinition role, boolean selected, int selectedRound) {
        var actions = role.abilityIds().stream().map(session.content()::ability)
            .filter(ability -> ability.trigger() == AbilityTrigger.ACTIVE_NIGHT)
            .filter(ability -> available(session, player, ability, selectedRound, false)).toList();
        if (selected) return !actions.isEmpty();
        return actions.stream().noneMatch(ability -> ability.choiceRequirement() == ChoiceRequirement.REQUIRED
            && available(session, player, ability, selectedRound, true)
            && (selectedRound == 0 || ability.resetPolicy() == UseResetPolicy.EACH_NIGHT || ability.maximumUses() < 0));
    }

    private static boolean available(GameSession session, UUID player, AbilityDefinition ability, int selectedRound, boolean necessary) {
        if (ability.id().equals("apprentice_choose")) {
            var team = net.methanium.veiled.game.content.role.definition.Team.NEUTRAL;
            for (var fact : session.ledger().timeline()) {
                if (fact.context().round() > selectedRound || fact.context().round() == selectedRound
                        && fact.context().phase() == net.methanium.veiled.game.session.state.MatchPhase.NIGHT_RESOLUTION) continue;
                if (fact.value() instanceof net.methanium.veiled.game.content.core.roles.state.SelectedRoleState.AllegianceChanged change
                        && change.player().equals(player)) team = change.next();
            }
            return team == net.methanium.veiled.game.content.role.definition.Team.NEUTRAL;
        }
        if (ability.availabilityRule() == AbilityAvailability.NOT_FIRST_NIGHT) return selectedRound > 0;
        if (ability.availabilityRule() == AbilityAvailability.EVERY_SECOND_NIGHT) return selectedRound % 2 == 1;
        if (ability.id().equals("professor_revive")) return selectedRound > 0
            && session.players().stream().anyMatch(candidate -> !PublicInformationDomains.aliveBeforeNight(session, candidate.id(), selectedRound));
        if (ability.id().equals("witch_curse")) return session.players().stream()
            .filter(candidate -> PublicInformationDomains.aliveBeforeNight(session, candidate.id(), selectedRound)).count() > 3;
        return !necessary || ability.availabilityRule() == AbilityAvailability.ALWAYS;
    }
}
