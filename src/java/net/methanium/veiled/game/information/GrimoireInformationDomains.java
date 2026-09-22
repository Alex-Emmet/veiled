package net.methanium.veiled.game.information;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RosterAllocator;

public final class GrimoireInformationDomains {
    private GrimoireInformationDomains() {}

    public static InformationDomain plausibleSnapshot() {
        return (session, request) -> {
            var observer = session.player(request.observer());
            RoleDefinition knownSelfRole = observer.role().definition();
            var ids = session.players().stream().map(player -> player.id()).toList();
            var sampled = new RosterAllocator().allocate(ids, session.publicPreset(), List.of(knownSelfRole),
                new Random(session.random().nextLong()));
            List<RoleDefinition> remaining = new ArrayList<>(sampled.selectedRoles());
            final List<RoleDefinition> sampledRoles = remaining;
            int selfIndex = java.util.stream.IntStream.range(0, sampledRoles.size())
                .filter(index -> sampledRoles.get(index).id().equals(knownSelfRole.id())).findFirst().orElseThrow();
            remaining.remove(selfIndex);
            remaining = new ArrayList<>(session.random().shuffled(remaining));
            List<GrimoireEntry> entries = new ArrayList<>();
            int index = 0;
            for (var player : session.players()) {
                RoleDefinition role = player.id().equals(observer.id()) ? knownSelfRole : remaining.get(index++);
                entries.add(new GrimoireEntry(player.id(), role.id(), role.team().name(), role.archetype().name(),
                    session.presentation().publiclyAlive(player.id()), List.of()));
            }
            return List.of(InformationValue.grimoire(entries));
        };
    }
}
