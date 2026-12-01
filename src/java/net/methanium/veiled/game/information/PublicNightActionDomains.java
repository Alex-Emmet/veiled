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
            && !role.abilityIds().contains("turncoat_choose") && selectionPossible(session, target, role, selected)));
        boolean possible = possible(session, observer, targets, mask, index + 1, constraints);
        constraints.removeLast();
        if (possible) return true;
        var currentExecutions = session.ledger().executions().stream()
            .filter(execution -> execution.died() && !execution.player().equals(target)
                && execution.round() >= holderStartRound(session, target, "turncoat")
                && execution.round() == session.round())
            .map(net.methanium.veiled.game.history.ExecutionRecord::player).toList();
        if (!selected || !currentExecutions.isEmpty()) {
            constraints.add(world -> {
                world.roleBeforeNight(target, role -> role.abilityIds().contains("turncoat_choose"));
                if (selected) {
                    // Earlier executions may have failed to arm a dysfunctional Turncoat. Its memory is private.
                    world.somePlayerBeforeNight(currentExecutions, role -> role.team() == net.methanium.veiled.game.role.Team.BAD);
                }
            });
            possible = possible(session, observer, targets, mask, index + 1, constraints);
            constraints.removeLast();
            if (possible) return true;
        }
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

    private static boolean selectionPossible(GameSession session, UUID player, RoleDefinition role, boolean selected) {
        var actions = role.abilityIds().stream().map(session.content()::ability)
            .filter(ability -> ability.trigger() == AbilityTrigger.ACTIVE_NIGHT)
            .filter(ability -> availability(session, player, role, ability) != Availability.NEVER).toList();
        if (selected) return !actions.isEmpty();
        return actions.stream().noneMatch(ability -> ability.choiceRequirement() == ChoiceRequirement.REQUIRED
            && availability(session, player, role, ability) == Availability.ALWAYS
            && (session.round() == holderStartRound(session, player, role.id())
                || ability.resetPolicy() == UseResetPolicy.EACH_NIGHT || ability.maximumUses() < 0));
    }

    private enum Availability { NEVER, MAYBE, ALWAYS }

    private static Availability availability(GameSession session, UUID player, RoleDefinition role, AbilityDefinition ability) {
        boolean available;
        if (ability.id().equals("scythe_anchor")) {
            // A previous successful anchor selection is private. Never force a new selection on an established route.
            return session.round() == holderStartRound(session, player, role.id()) ? Availability.ALWAYS : Availability.MAYBE;
        } else if (ability.id().equals("plaguebearer_infect")) available = infectionNight(session, player);
        else if (ability.id().equals("professor_revive")) available = session.round() > 0
            && session.players().stream().anyMatch(target -> !PublicInformationDomains.aliveBeforeNight(session, target.id()));
        else if (ability.id().equals("witch_curse")) available = session.players().stream()
            .filter(target -> PublicInformationDomains.aliveBeforeNight(session, target.id())).count() > 3;
        else if (ability.availabilityRule() == AbilityAvailability.NOT_FIRST_NIGHT) available = session.round() > 0;
        else if (ability.availabilityRule() == AbilityAvailability.EVERY_SECOND_NIGHT) available = session.round() % 2 == 1;
        else if (ability.availabilityRule() == AbilityAvailability.ALWAYS) available = true;
        // Custom rules may depend on private role or match memory, not public certainty.
        else return Availability.MAYBE;
        return available ? Availability.ALWAYS : Availability.NEVER;
    }

    /** Reconstructs the configured schedule without reading the holder's private memory. */
    public static boolean infectionNight(GameSession session, UUID player) {
        int offset = session.round() - holderStartRound(session, player, "plaguebearer");
        int interval = session.matchParameters().roleRules().get(
            net.methanium.veiled.config.role.CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL);
        return offset >= 0 && (interval == 0 ? offset == 0 : offset % interval == 0);
    }

    private static int holderStartRound(GameSession session, UUID player, String roleId) {
        int start = 0;
        for (var fact : session.ledger().timeline()) {
            if (fact.context().round() == session.round()
                    && fact.context().phase() == net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION) continue;
            if (fact.value() instanceof net.methanium.veiled.game.history.RoleChangeRecord change
                    && change.player().equals(player) && change.newRole().equals(roleId)) {
                start = change.round() + (fact.context().phase() == net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION ? 1 : 0);
            }
        }
        return start;
    }
}
