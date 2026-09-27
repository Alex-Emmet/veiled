package net.methanium.veiled.game.information;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.role.RosterPlanner;
import net.methanium.veiled.game.role.RosterScenario;

public final class PublicRosterPossibilities {
    private record EvilArchetypeCounts(int instigators, int accomplices) {}

    private PublicRosterPossibilities() {}

    public static PublicRosterModel model(GameSession session) {
        return new PublicRosterModel(session.players().size(), session.publicRosterScenarios());
    }

    public static PublicRosterModel model(RosterConfiguration configuration, int playerCount, RosterPlanner planner) {
        return new PublicRosterModel(playerCount, planner.publicScenarios(configuration, playerCount));
    }

    public static boolean roleCanBePresent(GameSession session, String roleId) {
        return model(session).roleCanAppear(roleId);
    }

    public static Set<Integer> possibleStartingEvilRegistrations(GameSession session) {
        return possibleStartingEvilRegistrations(model(session));
    }

    public static Set<Integer> possibleStartingEvilRegistrations(PublicRosterModel model) {
        Set<Integer> values = new LinkedHashSet<>();
        for (RosterScenario scenario : model.scenarios()) {
            int normalBad = scenario.actualCounts().accomplices() + scenario.actualCounts().instigators();
            values.add(normalBad);
            if (scenario.canContain("spy")) values.add(Math.max(0, normalBad - 1));
            if (scenario.canContain("recluse")) {
                values.add(Math.min(model.playerCount(), normalBad + 1));
            }
        }
        if (values.isEmpty()) {
            for (int evil = 0; evil <= model.playerCount(); evil++) values.add(evil);
        }
        return Set.copyOf(values);
    }

    public static Set<Integer> possibleChefCounts(GameSession session) {
        return possibleChefCounts(model(session));
    }

    public static Set<Integer> possibleChefCounts(PublicRosterModel model) {
        int players = model.playerCount();
        Set<Integer> result = new LinkedHashSet<>();
        for (int evil : possibleStartingEvilRegistrations(model)) {
            if (evil == 0) { result.add(0); continue; }
            if (evil == players) { result.add(players); continue; }
            int maximumRuns = Math.min(evil, players - evil);
            for (int runs = 1; runs <= maximumRuns; runs++) result.add(evil - runs);
        }
        return Set.copyOf(result);
    }

    public static Set<Integer> possibleClockmakerDistances(PublicRosterModel model) {
        Set<Integer> result = new java.util.TreeSet<>();
        for (RosterScenario scenario : model.scenarios()) {
            int instigators = scenario.actualCounts().instigators();
            int accomplices = scenario.actualCounts().accomplices();
            List<EvilArchetypeCounts> baseStates = new ArrayList<>();
            baseStates.add(new EvilArchetypeCounts(instigators, accomplices));
            if (scenario.canContain("spy") && accomplices > 0) baseStates.add(new EvilArchetypeCounts(instigators, accomplices - 1));
            for (EvilArchetypeCounts state : baseStates) {
                result.addAll(possibleNearestDistances(model.playerCount(), state.instigators(), state.accomplices()));
                if (scenario.canContain("recluse")) {
                    result.addAll(possibleNearestDistances(model.playerCount(), state.instigators() + 1, state.accomplices()));
                    result.addAll(possibleNearestDistances(model.playerCount(), state.instigators(), state.accomplices() + 1));
                }
            }
        }
        if (result.isEmpty()) result.add(0);
        return Set.copyOf(result);
    }

    public static Set<Integer> possibleEmpathCounts(GameSession session, int neighborSlots) {
        return possibleEmpathCounts(model(session), neighborSlots);
    }

    public static Set<Integer> possibleEmpathCounts(PublicRosterModel model, int neighborSlots) {
        int otherPlayers = model.playerCount() - 1;
        Set<Integer> result = new java.util.TreeSet<>();
        for (int registeredBad : possibleStartingEvilRegistrations(model)) {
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
        return possibleOracleCounts(model(session), dead);
    }

    public static Set<Integer> possibleOracleCounts(PublicRosterModel model, int dead) {
        int alive = model.playerCount() - dead;
        Set<Integer> result = new LinkedHashSet<>();
        for (int bad : possibleStartingEvilRegistrations(model)) {
            int minimum = Math.max(0, bad - alive);
            int maximum = Math.min(bad, dead);
            for (int badDead = minimum; badDead <= maximum; badDead++) result.add(badDead);
        }
        return Set.copyOf(result);
    }

    public static Set<Integer> possibleClockmakerDistances(GameSession session) {
        return possibleClockmakerDistances(model(session));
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

    public static boolean registeredArchetypeCanBeAbsent(GameSession session, RoleArchetype archetype) {
        return registeredArchetypeCanBeAbsent(model(session), archetype);
    }

    public static boolean registeredArchetypeCanBeAbsent(PublicRosterModel model, RoleArchetype archetype) {
        return model.scenarios().stream().anyMatch(scenario -> {
            int count = scenario.actualCounts().get(archetype);
            if (count == 0) return true;
            return switch (archetype) {
                case BURDENER -> count == 1 && scenario.canContain("recluse");
                case ACCOMPLICE -> count == 1 && scenario.canContain("spy");
                case VILLAGER, INSTIGATOR -> false;
            };
        });
    }

}
