package net.methanium.veiled.game.information;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RosterCounts;

public final class PublicRosterPossibilities {
    private record EvilArchetypeCounts(int instigators, int accomplices) {}

    private PublicRosterPossibilities() {}

    public static List<PublicRosterScenario> scenarios(GameSession session) {
        RosterCounts base = session.publicPreset().countsFor(session.players().size());
        List<RoleDefinition> modifiers = session.publicPreset().possibleRoleIds().stream()
            .map(RoleRegistry::get)
            .filter(role -> role.rosterModifier().changesRoster())
            .sorted(Comparator.comparing(RoleDefinition::id))
            .toList();
        List<PublicRosterScenario> output = new ArrayList<>();
        chooseModifiers(session, base, modifiers, 0, new ArrayList<>(), new EnumMap<>(RoleArchetype.class), output);
        return List.copyOf(output);
    }

    private static void chooseModifiers(GameSession session, RosterCounts base, List<RoleDefinition> modifiers,
            int index, List<RoleDefinition> selected, EnumMap<RoleArchetype, Integer> selectedCounts,
            List<PublicRosterScenario> output) {
        if (index >= modifiers.size()) {
            addScenarioIfValid(session, base, selected, selectedCounts, output);
            return;
        }
        RoleDefinition role = modifiers.get(index);
        chooseModifiers(session, base, modifiers, index + 1, selected, selectedCounts, output);
        int alreadySelected = selectedCounts.getOrDefault(role.archetype(), 0);
        if (alreadySelected >= base.get(role.archetype())) return;
        selected.add(role);
        selectedCounts.merge(role.archetype(), 1, Integer::sum);
        chooseModifiers(session, base, modifiers, index + 1, selected, selectedCounts, output);
        selected.removeLast();
        if (alreadySelected == 0) selectedCounts.remove(role.archetype());
        else selectedCounts.put(role.archetype(), alreadySelected);
    }

    private static void addScenarioIfValid(GameSession session, RosterCounts base, List<RoleDefinition> selected,
            EnumMap<RoleArchetype, Integer> selectedCounts, List<PublicRosterScenario> output) {
        if (!canFillInitialRoster(session, base, selectedCounts)) return;
        RosterCounts actual = base;
        for (RoleDefinition role : selected) actual = role.rosterModifier().modify(actual);
        if (actual.villagers() < 0 || actual.burdeners() < 0 || actual.accomplices() < 0 || actual.instigators() < 0
                || actual.total() != session.players().size()) return;
        for (RoleArchetype archetype : RoleArchetype.values()) {
            if (actual.get(archetype) < selectedCounts.getOrDefault(archetype, 0)) return;
        }
        output.add(new PublicRosterScenario(actual,
            selected.stream().map(RoleDefinition::id).collect(java.util.stream.Collectors.toUnmodifiableSet()),
            Map.copyOf(selectedCounts)));
    }

    private static boolean canFillInitialRoster(GameSession session, RosterCounts base,
            Map<RoleArchetype, Integer> selectedModifiers) {
        for (RoleArchetype archetype : RoleArchetype.values()) {
            long possible = session.publicPreset().possibleRoleIds().stream().map(RoleRegistry::get)
                .filter(role -> role.archetype() == archetype)
                .filter(role -> !role.rosterModifier().changesRoster()).count();
            int remaining = base.get(archetype) - selectedModifiers.getOrDefault(archetype, 0);
            if (possible < remaining) return false;
        }
        return true;
    }

    public static boolean roleCanBePresent(GameSession session, String roleId) {
        return scenarios(session).stream().anyMatch(scenario -> scenario.canContainRole(session, roleId));
    }

    public static Set<Integer> possibleStartingEvilRegistrations(GameSession session) {
        Set<Integer> values = new LinkedHashSet<>();
        for (PublicRosterScenario scenario : scenarios(session)) {
            int normalBad = scenario.counts().accomplices() + scenario.counts().instigators();
            values.add(normalBad);
            if (scenario.canContainRole(session, "spy")) values.add(Math.max(0, normalBad - 1));
            if (scenario.canContainRole(session, "recluse")) {
                values.add(Math.min(session.players().size(), normalBad + 1));
            }
        }
        if (values.isEmpty()) {
            for (int evil = 0; evil <= session.players().size(); evil++) values.add(evil);
        }
        return Set.copyOf(values);
    }

    public static Set<Integer> possibleChefCounts(GameSession session) {
        int players = session.players().size();
        Set<Integer> result = new LinkedHashSet<>();
        for (int evil : possibleStartingEvilRegistrations(session)) {
            if (evil == 0) { result.add(0); continue; }
            if (evil == players) { result.add(players); continue; }
            int maximumRuns = Math.min(evil, players - evil);
            for (int runs = 1; runs <= maximumRuns; runs++) result.add(evil - runs);
        }
        return Set.copyOf(result);
    }

    public static Set<Integer> possibleEmpathCounts(GameSession session, int neighborSlots) {
        int otherPlayers = session.players().size() - 1;
        Set<Integer> result = new java.util.TreeSet<>();
        for (int registeredBad : possibleStartingEvilRegistrations(session)) {
            int outsideNeighbors = otherPlayers - neighborSlots;
            int minimum = Math.max(0, registeredBad - outsideNeighbors);
            int maximum = Math.min(neighborSlots, registeredBad);
            for (int count = minimum; count <= maximum; count++) result.add(count);
        }
        return Set.copyOf(result);
    }

    public static Set<Integer> possibleOracleCounts(GameSession session) {
        int dead = (int) session.players().stream()
            .filter(player -> !player.alive()).count();
        int alive = session.players().size() - dead;
        Set<Integer> result = new LinkedHashSet<>();
        for (int bad : possibleStartingEvilRegistrations(session)) {
            int minimum = Math.max(0, bad - alive);
            int maximum = Math.min(bad, dead);
            for (int badDead = minimum; badDead <= maximum; badDead++) result.add(badDead);
        }
        return Set.copyOf(result);
    }

    public static Set<Integer> possibleClockmakerDistances(GameSession session) {
        Set<Integer> result = new java.util.TreeSet<>();
        for (EvilArchetypeCounts counts : possibleEvilArchetypeCounts(session)) {
            result.addAll(possibleNearestDistances(session.players().size(), counts.instigators(), counts.accomplices()));
        }
        if (result.isEmpty()) result.add(0);
        return Set.copyOf(result);
    }

    private static Set<Integer> possibleNearestDistances(int seats, int instigators, int accomplices) {
        Set<Integer> result = new java.util.TreeSet<>();
        if (instigators == 0 || accomplices == 0) return Set.of(0);
        for (Set<Integer> demons : indexCombinations(seats, instigators)) {
            List<Integer> free = java.util.stream.IntStream.range(0, seats)
                .filter(index -> !demons.contains(index)).boxed().toList();
            for (Set<Integer> relative : indexCombinations(free.size(), accomplices)) {
                Set<Integer> minions = relative.stream().map(free::get).collect(java.util.stream.Collectors.toSet());
                int nearest = Integer.MAX_VALUE;
                for (int demon : demons) for (int minion : minions) {
                    int clockwise = Math.floorMod(minion - demon, seats);
                    int counterClockwise = Math.floorMod(demon - minion, seats);
                    nearest = Math.min(nearest, Math.min(clockwise, counterClockwise));
                }
                result.add(nearest);
            }
        }
        return result;
    }

    private static List<Set<Integer>> indexCombinations(int size, int amount) {
        List<Set<Integer>> result = new ArrayList<>();
        buildIndexCombinations(0, size, amount, new LinkedHashSet<>(), result);
        return result;
    }

    private static void buildIndexCombinations(int next, int size, int remaining, LinkedHashSet<Integer> current,
            List<Set<Integer>> result) {
        if (remaining == 0) {
            result.add(Set.copyOf(current));
            return;
        }
        for (int index = next; index <= size - remaining; index++) {
            current.add(index);
            buildIndexCombinations(index + 1, size, remaining - 1, current, result);
            current.remove(index);
        }
    }

    private static Set<EvilArchetypeCounts> possibleEvilArchetypeCounts(GameSession session) {
        Set<EvilArchetypeCounts> result = new LinkedHashSet<>();
        for (PublicRosterScenario scenario : scenarios(session)) {
            int instigators = scenario.counts().instigators();
            int accomplices = scenario.counts().accomplices();
            List<EvilArchetypeCounts> baseStates = new ArrayList<>();
            baseStates.add(new EvilArchetypeCounts(instigators, accomplices));
            if (scenario.canContainRole(session, "spy") && accomplices > 0) {
                baseStates.add(new EvilArchetypeCounts(instigators, accomplices - 1));
            }
            for (EvilArchetypeCounts state : baseStates) {
                result.add(state);
                if (scenario.canContainRole(session, "recluse")) {
                    result.add(new EvilArchetypeCounts(state.instigators() + 1, state.accomplices()));
                    result.add(new EvilArchetypeCounts(state.instigators(), state.accomplices() + 1));
                }
            }
        }
        return Set.copyOf(result);
    }

    public static boolean registeredArchetypeCanBeAbsent(GameSession session, RoleArchetype archetype) {
        return scenarios(session).stream().anyMatch(scenario -> {
            int count = scenario.counts().get(archetype);
            if (count == 0) return true;
            return switch (archetype) {
                case BURDENER -> count == 1 && scenario.canContainRole(session, "recluse");
                case ACCOMPLICE -> count == 1 && scenario.canContainRole(session, "spy");
                case VILLAGER, INSTIGATOR -> false;
            };
        });
    }

}
