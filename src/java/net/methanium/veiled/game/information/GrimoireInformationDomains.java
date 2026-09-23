package net.methanium.veiled.game.information;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RosterAllocator;

public final class GrimoireInformationDomains {
    private GrimoireInformationDomains() {}

    public static InformationDomain plausibleSnapshot() {
        return InformationDomains.includingTruth((session, request) -> {
            var observer = session.player(request.observer());
            RoleDefinition knownSelfRole = observer.role().definition();
            var ids = session.playersBySeat().stream().map(player -> player.id()).toList();
            Random random = new Random(session.seed());
            var sampled = new RosterAllocator().allocate(ids, session.publicPreset(), List.of(knownSelfRole), random);
            List<RoleDefinition> remaining = new ArrayList<>(sampled.selectedRoles());
            final List<RoleDefinition> sampledRoles = remaining;
            int selfIndex = java.util.stream.IntStream.range(0, sampledRoles.size())
                .filter(index -> sampledRoles.get(index).id().equals(knownSelfRole.id())).findFirst().orElseThrow();
            remaining.remove(selfIndex);
            java.util.Collections.shuffle(remaining, random);
            List<GrimoireEntry> entries = new ArrayList<>();
            int index = 0;
            for (var player : session.playersBySeat()) {
                RoleDefinition role = player.id().equals(observer.id()) ? knownSelfRole : remaining.get(index++);
                entries.add(new GrimoireEntry(player.id(), role.id(), role.team().name(), role.archetype().name(),
                    player.alive(), List.of()));
            }
            InformationValue alternative = InformationValue.grimoire(entries);
            if (alternative.equals(request.trueValue())) {
                List<Integer> movable = java.util.stream.IntStream.range(0, entries.size())
                    .filter(position -> !entries.get(position).player().equals(request.observer()))
                    .boxed().toList();
                if (movable.size() < 2) throw new IllegalStateException("Spy Grimoire requires two other players");
                int firstIndex = movable.get(0);
                int secondIndex = movable.get(1);
                GrimoireEntry first = entries.get(firstIndex);
                GrimoireEntry second = entries.get(secondIndex);
                entries.set(firstIndex, new GrimoireEntry(first.player(), second.roleId(), second.team(),
                    second.archetype(), first.alive(), first.statuses()));
                entries.set(secondIndex, new GrimoireEntry(second.player(), first.roleId(), first.team(),
                    first.archetype(), second.alive(), second.statuses()));
                alternative = InformationValue.grimoire(entries);
                if (alternative.equals(request.trueValue())) {
                    throw new IllegalStateException("Could not create distinct Spy Grimoire");
                }
            }
            return List.of(alternative);
        });
    }
}
