package net.methanium.veiled.game.production;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import net.methanium.veiled.game.action.ResolutionContext;
import net.methanium.veiled.game.information.InformationDomain;
import net.methanium.veiled.game.information.InformationDomains;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

public final class ProductionInformationDomains {
    private ProductionInformationDomains() {}

    public static InformationDomain chef(ResolutionContext context) {
        int seats = context.session().players().size();
        int bad = registeredBadCount(context);
        Set<Integer> possible = new TreeSet<>();
        if (bad == 0 || bad == seats) {
            possible.add(bad);
        } else {
            for (int runs = 1; runs <= Math.min(bad, seats - bad); runs++) possible.add(bad - runs);
        }
        return InformationDomains.integers(possible);
    }

    public static InformationDomain empath(ResolutionContext context, int neighborSlots) {
        int players = context.session().players().size();
        int bad = registeredBadCount(context);
        int outsideNeighbors = players - 1 - neighborSlots;
        return InformationDomains.integerRange(Math.max(0, bad - outsideNeighbors), Math.min(neighborSlots, bad));
    }

    public static InformationDomain oracle(ResolutionContext context) {
        int totalPlayers = context.session().players().size();
        int deadPlayers = (int) context.session().players().stream().filter(player -> !player.alive()).count();
        int registeredBad = registeredBadCount(context);
        int registeredGood = totalPlayers - registeredBad;
        return InformationDomains.integerRange(Math.max(0, deadPlayers - registeredGood), Math.min(deadPlayers, registeredBad));
    }

    public static InformationDomain clockmaker(ResolutionContext context) {
        int seats = context.session().players().size();
        int instigators = countArchetype(context, RoleArchetype.INSTIGATOR);
        int accomplices = countArchetype(context, RoleArchetype.ACCOMPLICE);
        if (instigators == 0 || accomplices == 0) return InformationDomains.integers(Set.of(0));

        Set<Integer> distances = new TreeSet<>();
        for (Set<Integer> instigators : combinations(seats, instigators)) {
            List<Integer> free = java.util.stream.IntStream.range(0, seats)
                .filter(index -> !instigators.contains(index)).boxed().toList();
            for (Set<Integer> relative : combinations(free.size(), accomplices)) {
                Set<Integer> accomplices = relative.stream().map(free::get).collect(java.util.stream.Collectors.toSet());
                int nearest = Integer.MAX_VALUE;
                for (int instigator : instigators) for (int accomplice : accomplices) {
                    int clockwise = Math.floorMod(accomplice - instigator, seats);
                    int counterClockwise = Math.floorMod(instigator - accomplice, seats);
                    nearest = Math.min(nearest, Math.min(clockwise, counterClockwise));
                }
                distances.add(nearest);
            }
        }
        return InformationDomains.integers(distances);
    }

    private static int registeredBadCount(ResolutionContext context) {
        return (int) context.session().players().stream()
            .filter(player -> context.registration().resolve(player.id()).team() == Team.BAD).count();
    }

    private static int countArchetype(ResolutionContext context, RoleArchetype archetype) {
        return (int) context.session().players().stream()
            .filter(player -> context.registration().resolve(player.id()).archetype() == archetype).count();
    }

    private static List<Set<Integer>> combinations(int size, int amount) {
        List<Set<Integer>> result = new ArrayList<>();
        buildCombinations(0, size, amount, new LinkedHashSet<>(), result);
        return result;
    }

    private static void buildCombinations(int next, int size, int remaining, LinkedHashSet<Integer> current,
            List<Set<Integer>> result) {
        if (remaining == 0) {
            result.add(Set.copyOf(current));
            return;
        }
        for (int index = next; index <= size - remaining; index++) {
            current.add(index);
            buildCombinations(index + 1, size, remaining - 1, current, result);
            current.remove(index);
        }
    }
}
