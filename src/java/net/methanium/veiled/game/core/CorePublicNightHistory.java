package net.methanium.veiled.game.core;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.information.InformationDomain;
import net.methanium.veiled.game.information.InformationDomains;
import net.methanium.veiled.game.information.PublicWorldQuery;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.Team;

/** Public explanations of night deaths. Death sources and registration snapshots are never inputs. */
final class CorePublicNightHistory {
    private CorePublicNightHistory() {}

    private record Contribution(UUID source, RoleDefinition role, Set<UUID> victims, UUID linkedGood, boolean instigatorLink) {}

    static InformationDomain coroner(UUID observer) {
        return (session, request) -> {
            var deaths = session.ledger().deathsTonight(session.round()).stream()
                .map(net.methanium.veiled.game.death.DeathRecord::victim).collect(java.util.stream.Collectors.toSet());
            if (deaths.isEmpty()) return InformationDomains.booleans(true, false).candidates(session, request);
            var contributions = contributions(session, deaths);
            boolean no = explain(session, observer, deaths, contributions, new ArrayList<>(), false);
            boolean yes = explain(session, observer, deaths, contributions, new ArrayList<>(), true);
            return InformationDomains.booleans(no, yes).candidates(session, request);
        };
    }

    private static boolean explain(GameSession session, UUID observer, Set<UUID> remaining,
            List<Contribution> contributions, List<Contribution> chosen, boolean requireGood) {
        if (remaining.isEmpty()) {
            if (requireGood && chosen.stream().noneMatch(contribution -> contribution.role().team() == Team.GOOD)) return false;
            var world = new PublicWorldQuery(session, observer);
            for (var contribution : chosen) {
                world.roleBeforeNight(contribution.source(), role -> role.id().equals(contribution.role().id()));
                if (contribution.role().abilityIds().contains("plaguebearer_infect")) {
                    for (UUID victim : contribution.victims()) world.roleBeforeNight(victim, role ->
                        role.archetype() == net.methanium.veiled.game.role.RoleArchetype.BURDENER
                            || role.archetype() == net.methanium.veiled.game.role.RoleArchetype.ACCOMPLICE);
                }
                if (contribution.role().abilityIds().contains("hunter_guess")) {
                    for (UUID victim : contribution.victims()) world.roleBeforeNight(victim, role -> role.team() != Team.BAD);
                }
                if (contribution.role().abilityIds().contains("tinkerer_death_check") && chosen.size() == 1) {
                    world.somePlayerBeforeNight(session.playersBySeat().stream()
                        .filter(player -> !player.id().equals(contribution.source()) && aliveBeforeNight(session, player.id(), session.round()))
                        .map(net.methanium.veiled.game.player.GamePlayer::id).toList(), role -> role.abilityIds().stream()
                            .map(session.content()::ability).anyMatch(ability ->
                                ability.trigger() == net.methanium.veiled.game.ability.AbilityTrigger.ACTIVE_NIGHT
                                    && ability.targetSpec().maximumPlayers() > 0));
                }
                if (contribution.role().abilityIds().contains("godfather_kill")) world.somePlayer(
                    session.ledger().deathsToday(session.round()).stream()
                        .filter(death -> death.phase() != net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION)
                        .map(net.methanium.veiled.game.death.DeathRecord::victim).toList(),
                    role -> role.archetype() == net.methanium.veiled.game.role.RoleArchetype.BURDENER);
                if (contribution.linkedGood() != null) world.role(contribution.linkedGood(), role -> role.team() == Team.GOOD);
                if (contribution.instigatorLink() && chosen.stream().noneMatch(kill ->
                        kill.role().archetype() == net.methanium.veiled.game.role.RoleArchetype.INSTIGATOR
                        && kill.victims().contains(contribution.linkedGood()))) return false;
            }
            if (!requireGood) {
                for (var fact : session.ledger().timeline()) {
                    if (fact.context().round() != session.round() || fact.context().phase() == net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION
                            || !(fact.value() instanceof net.methanium.veiled.game.history.PublicActionRecord action)
                            || !action.abilityId().equals("moonchild_choice")
                            || !(action.target() instanceof AbilityTarget.PlayerTarget target)
                            || !session.ledger().deathsTonight(session.round()).stream().anyMatch(death -> death.victim().equals(target.playerId()))) continue;
                    world.role(action.actor(), role -> role.abilityIds().contains("moonchild_choice"));
                    world.role(target.playerId(), role -> role.team() != Team.GOOD);
                }
            }
            return world.possible();
        }
        UUID victim = remaining.iterator().next();
        for (var contribution : contributions) {
            if (!contribution.victims().contains(victim) || !requireGood && contribution.role().team() == Team.GOOD
                    || chosen.stream().anyMatch(previous -> previous.source().equals(contribution.source()))) continue;
            chosen.add(contribution);
            var next = new LinkedHashSet<>(remaining);
            next.removeAll(contribution.victims());
            if (explain(session, observer, next, contributions, chosen, requireGood)) return true;
            chosen.removeLast();
        }
        return false;
    }

    private static List<Contribution> contributions(GameSession session, Set<UUID> deaths) {
        List<Contribution> result = new ArrayList<>();
        for (var source : session.playersBySeat()) for (String roleId : session.possibleRoleIds()) {
            var role = session.content().role(roleId);
            var abilities = role.abilityIds();
            int attacks = 0;
            boolean aliveBeforeNight = aliveBeforeNight(session, source.id(), session.round());
            if (aliveBeforeNight && abilities.contains("assassin_kill")) attacks = 1;
            if (aliveBeforeNight && abilities.contains("scythe_anchor")) attacks = 1;
            // A committed Adder attack survives its source's death.
            if (session.round() > 0 && abilities.contains("adder_poison")
                    && aliveBeforeNight(session, source.id(), session.round() - 1)) attacks = 1;
            if (aliveBeforeNight && session.round() > 0) {
                if (abilities.contains("imp_kill") || abilities.contains("fang_gu_kill")
                        || abilities.contains("hitman_kill") || abilities.contains("hunter_guess")) attacks = 1;
                if (abilities.contains("shabaloth_kill")) attacks = 2;
                if (abilities.contains("greater_imp_kill")) attacks = 2;
                if (abilities.contains("hydra_resolve")) attacks = 2;
                if (abilities.contains("po_kill")) attacks = session.round() > 1 ? 3 : 1;
                if (abilities.contains("godfather_kill") && !session.ledger().deathsToday(session.round()).isEmpty()) attacks = 1;
            }
            if (aliveBeforeNight && abilities.contains("plaguebearer_infect")
                    && net.methanium.veiled.game.information.PublicNightActionDomains.infectionNight(session, source.id())) attacks = 1;
            if (attacks > 0) {
                for (int amount = 1; amount <= Math.min(attacks, deaths.size()); amount++)
                    groups(source.id(), role, List.copyOf(deaths), amount, 0, new LinkedHashSet<>(), result);
            }
            if (aliveBeforeNight && deaths.contains(source.id()) && session.round() > 0 && abilities.contains("gambler_guess"))
                result.add(new Contribution(source.id(), role, Set.of(source.id()), null, false));
            if (aliveBeforeNight && deaths.contains(source.id()) && abilities.contains("tinkerer_death_check"))
                result.add(new Contribution(source.id(), role, Set.of(source.id()), null, false));
            if (aliveBeforeNight && deaths.contains(source.id()) && abilities.contains("grandmother_death")) {
                for (UUID linked : deaths) if (!linked.equals(source.id()))
                    result.add(new Contribution(source.id(), role, Set.of(source.id()), linked, true));
            }
            if (abilities.contains("moonchild_choice")) {
                session.ledger().publicActions().stream().filter(action -> action.round() == session.round()
                    && action.actor().equals(source.id()) && action.abilityId().equals("moonchild_choice"))
                    .filter(action -> action.target() instanceof AbilityTarget.PlayerTarget)
                    .map(action -> ((AbilityTarget.PlayerTarget) action.target()).playerId()).filter(deaths::contains)
                    .forEach(target -> result.add(new Contribution(source.id(), role, Set.of(target), target, false)));
            }
        }
        return result;
    }

    private static boolean aliveBeforeNight(GameSession session, UUID player, int round) {
        boolean alive = true;
        for (var fact : session.ledger().timeline()) {
            if (fact.context().round() > round || fact.context().round() == round
                    && fact.context().phase() == net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION) continue;
            if (fact.value() instanceof net.methanium.veiled.game.death.DeathRecord death && death.victim().equals(player)) alive = false;
            if (fact.value() instanceof net.methanium.veiled.game.history.RevivalRecord revival && revival.target().equals(player)) alive = true;
        }
        return alive;
    }

    private static void groups(UUID source, RoleDefinition role, List<UUID> victims, int amount, int next,
            LinkedHashSet<UUID> group, List<Contribution> result) {
        if (group.size() == amount) {
            if (group.contains(source) && (role.abilityIds().contains("assassin_kill") || role.abilityIds().contains("godfather_kill")
                    || role.abilityIds().contains("hitman_kill") || role.abilityIds().contains("hunter_guess")
                    || role.abilityIds().contains("scythe_anchor") || role.abilityIds().contains("adder_poison")
                    || role.abilityIds().contains("plaguebearer_infect")
                    || role.abilityIds().contains("greater_imp_kill") && group.size() > 1)) return;
            result.add(new Contribution(source, role, Set.copyOf(group), null, false));
            return;
        }
        for (int index = next; index <= victims.size() - (amount - group.size()); index++) {
            group.add(victims.get(index));
            groups(source, role, victims, amount, index + 1, group, result);
            group.remove(victims.get(index));
        }
    }
}
