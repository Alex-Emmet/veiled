package net.methanium.veiled.game.knowledge.information.domain;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import net.methanium.veiled.config.role.CoreRoleRuleSettings;
import net.methanium.veiled.game.content.core.abilities.policy.PlagueSchedule;
import net.methanium.veiled.game.content.core.roles.state.SelectedRoleState;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicWorldQuery;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.session.state.MatchPhase;

/** Counts selections in joint role worlds, without consulting private action decisions. */
public final class PublicNightActionDomains {
    private PublicNightActionDomains() {}

    public static InformationDomain chambermaid(UUID observer, List<UUID> targets) {
        return InputInformationDomain.resumable((session, request) ->
            chambermaid(observer, targets, session.round()).beginCapture(session, request));
    }

    public static InputInformationDomain chambermaid(UUID observer, List<UUID> targets, int selectedRound) {
        var selected = List.copyOf(targets);
        if (selected.size() >= Integer.SIZE - 1) throw new IllegalArgumentException("Too many Chambermaid targets");
        return InputInformationDomain.resumable((session, request) -> {
            var deaths = session.ledger().deathsToday(selectedRound).stream()
                .filter(death -> death.phase() != MatchPhase.NIGHT_RESOLUTION).map(DeathRecord::victim).toList();
            var neutral = new java.util.LinkedHashMap<UUID, Team>();
            session.playersBySeat().forEach(player -> neutral.put(player.id(), Team.NEUTRAL));
            for (var fact : session.ledger().facts(SelectedRoleState.AllegianceChanged.class)) {
                if (fact.context().round() > selectedRound || fact.context().round() == selectedRound
                        && fact.context().phase() == MatchPhase.NIGHT_RESOLUTION) continue;
                neutral.put(fact.value().player(), fact.value().next());
            }
            var apprenticeNeutral = neutral.entrySet().stream().filter(entry -> entry.getValue() == Team.NEUTRAL)
                .map(java.util.Map.Entry::getKey).toList();
            var seats = session.playersBySeat().stream().map(player -> player.id()).toList();
            var executions = session.ledger().successfulExecutionsInRound(selectedRound).stream()
                .map(ExecutionRecord::player).toList();
            int plagueInterval = session.matchParameters().roleRules().get(CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL);
            var alive = PublicInformationDomains.beginAliveBeforeNight(session, selectedRound);
            return PublicWorldQuery.beginCapture(session, observer, Set.of(), Set.of(selectedRound)).then(world -> alive.map(living ->
                new ChambermaidInputs(world, selected, selectedRound,
                    seats.stream().filter(living::contains).toList(), deaths, apprenticeNeutral, seats.size(),
                    executions, plagueInterval)));
        });
    }

    record ChambermaidInputs(PublicWorldQuery.Inputs world, List<UUID> targets, int selectedRound,
            List<UUID> livingBeforeNight, List<UUID> daytimeDeaths, List<UUID> apprenticeNeutral, int players,
            List<UUID> executions, int plagueInterval) implements DomainInputs {
        ChambermaidInputs {
            targets = List.copyOf(targets);
            livingBeforeNight = List.copyOf(livingBeforeNight);
            daytimeDeaths = List.copyOf(daytimeDeaths);
            apprenticeNeutral = List.copyOf(apprenticeNeutral);
        }

        @Override
        public ExactWork<List<InformationValue>> beginEnumeration() {
            return PublicInformationDomains.possibleMaskCounts(targets.size(),
                mask -> DomainSearch.any(new Branches(alternatives(mask)), branch -> {
                    var query = new PublicWorldQuery(world);
                    branch.forEach(constraint -> constraint.accept(query));
                    return query.beginWork();
                }));
        }

        private List<List<Consumer<PublicWorldQuery>>> alternatives(long mask) {
            var result = new ArrayList<List<Consumer<PublicWorldQuery>>>();
            for (int index = 0; index < targets.size(); index++) {
                UUID target = targets.get(index);
                boolean selected = (mask & 1L << index) != 0;
                var options = new ArrayList<Consumer<PublicWorldQuery>>();
                options.add(world -> world.roleBeforeNight(target, selectedRound, (role, start) -> !role.abilityIds().contains("godfather_kill")
                    && !role.abilityIds().contains("turncoat_choose")
                    && selectionPossible(target, role, start, selected)));
                var otherExecutions = executions.stream().filter(player -> !player.equals(target)).toList();
                if (!selected || !otherExecutions.isEmpty()) {
                    options.add(world -> {
                        world.roleBeforeNight(target, selectedRound, role -> role.abilityIds().contains("turncoat_choose"));
                        if (selected) world.somePlayerBeforeNight(otherExecutions, selectedRound, role -> role.team() == Team.BAD);
                    });
                }
                if (selected && selectedRound > 0) {
                    options.add(world -> world.roleBeforeNight(target, selectedRound,
                            role -> role.id().equals("hydra") || role.archetype() == RoleArchetype.ACCOMPLICE)
                        .somePlayerBeforeNight(livingBeforeNight, selectedRound, role -> role.id().equals("hydra")));
                }
                if (!selected || selectedRound > 0 && !daytimeDeaths.isEmpty()) {
                    options.add(world -> {
                        world.roleBeforeNight(target, selectedRound, role -> role.abilityIds().contains("godfather_kill"));
                        if (selected) world.somePlayerBeforeNight(daytimeDeaths, selectedRound, role -> role.archetype() == RoleArchetype.BURDENER);
                        else if (selectedRound > 0) daytimeDeaths.forEach(player -> world.roleBeforeNight(player, selectedRound,
                            role -> role.archetype() != RoleArchetype.BURDENER));
                    });
                }
                result.add(List.copyOf(options));
            }
            return List.copyOf(result);
        }

        private boolean selectionPossible(UUID player, RoleDefinition role, int start, boolean selected) {
            var actions = role.abilityIds().stream().map(world.content()::ability)
                .filter(ability -> ability.trigger() == AbilityTrigger.ACTIVE_NIGHT)
                .filter(ability -> available(player, ability, start, false)).toList();
            if (selected) return !actions.isEmpty();
            return actions.stream().noneMatch(ability -> ability.choiceRequirement() == ChoiceRequirement.REQUIRED
                && available(player, ability, start, true)
                && (selectedRound == start || ability.resetPolicy() == UseResetPolicy.EACH_NIGHT || ability.maximumUses() < 0));
        }

        private boolean available(UUID player, AbilityDefinition ability, int start, boolean necessary) {
            if (ability.id().equals("scythe_anchor")) return !necessary || selectedRound == start;
            if (ability.id().equals("plaguebearer_infect")) return PlagueSchedule.infectionNight(selectedRound, start, plagueInterval);
            if (ability.id().equals("apprentice_choose")) return apprenticeNeutral.contains(player);
            if (ability.availabilityRule() == AbilityAvailability.NOT_FIRST_NIGHT) return selectedRound > 0;
            if (ability.availabilityRule() == AbilityAvailability.EVERY_SECOND_NIGHT) return selectedRound % 2 == 1;
            if (ability.id().equals("professor_revive")) return selectedRound > 0 && livingBeforeNight.size() < players;
            if (ability.id().equals("witch_curse")) return livingBeforeNight.size() > 3;
            return !necessary || ability.availabilityRule() == AbilityAvailability.ALWAYS;
        }
    }

    // Lazily walks every choice of one alternative per target, in depth-first order.
    private static final class Branches implements Iterator<List<Consumer<PublicWorldQuery>>> {
        private final List<List<Consumer<PublicWorldQuery>>> options;
        private final int[] indexes;
        private boolean remaining;

        private Branches(List<List<Consumer<PublicWorldQuery>>> options) {
            this.options = options;
            indexes = new int[options.size()];
            remaining = options.stream().noneMatch(List::isEmpty);
        }

        @Override
        public boolean hasNext() {
            return remaining;
        }

        @Override
        public List<Consumer<PublicWorldQuery>> next() {
            if (!remaining) throw new NoSuchElementException();
            var branch = new ArrayList<Consumer<PublicWorldQuery>>(indexes.length);
            for (int index = 0; index < indexes.length; index++) branch.add(options.get(index).get(indexes[index]));
            int position = indexes.length - 1;
            while (position >= 0 && indexes[position] == options.get(position).size() - 1) indexes[position--] = 0;
            if (position < 0) remaining = false;
            else indexes[position]++;
            return branch;
        }
    }
}
