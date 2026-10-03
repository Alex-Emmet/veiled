package net.methanium.veiled.game.information;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.AbilityAvailability;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.ability.UseResetPolicy;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;

/** Counts selections in joint role worlds, without consulting private action decisions. */
public final class PublicNightActionDomains {
    private PublicNightActionDomains() {}

    public static InformationDomain chambermaid(UUID observer, List<UUID> targets) {
        return (session, request) -> {
            var counts = new java.util.TreeSet<Integer>();
            for (int mask = 0; mask < 1 << targets.size(); mask++) {
                if (possible(session, observer, targets, mask, 0, new java.util.ArrayList<>()))
                    counts.add(Integer.bitCount(mask));
            }
            return counts.stream().map(InformationValue::integer).toList();
        };
    }

    private static boolean possible(GameSession session, UUID observer, List<UUID> targets, int mask,
            int index, List<java.util.function.Consumer<PublicWorldQuery>> constraints) {
        if (index == targets.size()) {
            var world = new PublicWorldQuery(session, observer);
            constraints.forEach(constraint -> constraint.accept(world));
            return world.possible();
        }
        UUID target = targets.get(index);
        boolean selected = (mask & 1 << index) != 0;
        constraints.add(world -> world.roleBeforeNight(target, role -> !role.abilityIds().contains("godfather_kill")
            && selectionPossible(session, role, selected)));
        boolean possible = possible(session, observer, targets, mask, index + 1, constraints);
        constraints.removeLast();
        if (possible) return true;
        if (selected && session.round() > 0) {
            var living = session.playersBySeat().stream()
                .filter(player -> PublicInformationDomains.aliveBeforeNight(session, player.id()))
                .map(net.methanium.veiled.game.player.GamePlayer::id).toList();
            constraints.add(world -> world.roleBeforeNight(target,
                role -> role.id().equals("hydra") || role.archetype() == RoleArchetype.ACCOMPLICE)
                .somePlayerBeforeNight(living, role -> role.id().equals("hydra")));
            possible = possible(session, observer, targets, mask, index + 1, constraints);
            constraints.removeLast();
            if (possible) return true;
        }
        if (selected && session.round() > 0) {
            constraints.add(world -> {
                world.roleBeforeNight(target, role -> role.id().equals("hydra")
                    || role.archetype() == RoleArchetype.ACCOMPLICE);
                world.somePlayerBeforeNight(session.playersBySeat().stream()
                    .filter(player -> PublicInformationDomains.aliveBeforeNight(session, player.id()))
                    .map(player -> player.id()).toList(), role -> role.id().equals("hydra"));
            });
            possible = possible(session, observer, targets, mask, index + 1, constraints);
            constraints.removeLast();
            if (possible) return true;
        }
        var deaths = session.ledger().deathsToday(session.round()).stream()
            .filter(death -> death.phase() != net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION)
            .map(net.methanium.veiled.game.death.DeathRecord::victim).toList();
        if (selected && (session.round() == 0 || deaths.isEmpty())) return false;
        constraints.add(world -> {
            world.roleBeforeNight(target, role -> role.abilityIds().contains("godfather_kill"));
            if (selected) world.somePlayerBeforeNight(deaths, role -> role.archetype() == RoleArchetype.BURDENER);
            else if (session.round() > 0) deaths.forEach(player -> world.roleBeforeNight(player,
                role -> role.archetype() != RoleArchetype.BURDENER));
        });
        possible = possible(session, observer, targets, mask, index + 1, constraints);
        constraints.removeLast();
        return possible;
    }

    private static boolean selectionPossible(GameSession session, RoleDefinition role, boolean selected) {
        var actions = role.abilityIds().stream().map(session.content()::ability)
            .filter(ability -> ability.trigger() == AbilityTrigger.ACTIVE_NIGHT)
            .filter(ability -> available(session, ability)).toList();
        if (selected) return !actions.isEmpty();
        return actions.stream().noneMatch(ability -> ability.choiceRequirement() == ChoiceRequirement.REQUIRED
            && (session.round() == 0 || ability.resetPolicy() == UseResetPolicy.EACH_NIGHT || ability.maximumUses() < 0));
    }

    private static boolean available(GameSession session, AbilityDefinition ability) {
        if (ability.availabilityRule() == AbilityAvailability.NOT_FIRST_NIGHT) return session.round() > 0;
        if (ability.availabilityRule() == AbilityAvailability.EVERY_SECOND_NIGHT) return session.round() % 2 == 1;
        if (ability.id().equals("professor_revive")) return session.round() > 0
            && session.players().stream().anyMatch(player -> !PublicInformationDomains.aliveBeforeNight(session, player.id()));
        if (ability.id().equals("witch_curse")) return session.players().stream()
            .filter(player -> PublicInformationDomains.aliveBeforeNight(session, player.id())).count() > 3;
        return true;
    }
}
