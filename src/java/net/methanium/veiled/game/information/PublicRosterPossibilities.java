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

    public static Set<Integer> possibleOracleCounts(GameSession session) {
        int dead = (int) session.players().stream()
            .filter(player -> !session.presentation().publiclyAlive(player.id())).count();
        int alive = session.players().size() - dead;
        Set<Integer> result = new LinkedHashSet<>();
        for (PublicRosterScenario scenario : scenarios(session)) {
            int bad = scenario.counts().accomplices() + scenario.counts().instigators();
            int minimum = Math.max(0, bad - alive);
            int maximum = Math.min(bad, dead);
            for (int badDead = minimum; badDead <= maximum; badDead++) {
                result.add(badDead);
                if (scenario.canContainRole(session, "recluse") && badDead < dead) result.add(badDead + 1);
            }
        }
        return Set.copyOf(result);
    }

    public static boolean librarianNoneCanBeTrue(GameSession session) {
        return scenarios(session).stream().anyMatch(scenario -> {
            int burdeners = scenario.counts().burdeners();
            return burdeners == 0 || (burdeners == 1 && scenario.canContainRole(session, "recluse"));
        });
    }
}
