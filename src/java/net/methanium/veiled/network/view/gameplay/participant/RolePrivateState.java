package net.methanium.veiled.network.view.gameplay.participant;

import java.util.List;
import java.util.UUID;

// The Lunatic markers contain the identities presented to this recipient.
public record RolePrivateState(
        List<String> hitmanTargets, List<String> hitmanCompleted, int hunterTrophies,
        List<UUID> plaguePlayers, List<UUID> hostessNeighbours,
        List<UUID> adderPoisonPlayers, List<UUID> adderKillPlayers,
        List<LunaticDecisionView> observedLunaticDecisions, List<UUID> knownLunaticPlayers) {
    public RolePrivateState {
        hitmanTargets = List.copyOf(hitmanTargets);
        hitmanCompleted = List.copyOf(hitmanCompleted);
        plaguePlayers = List.copyOf(plaguePlayers);
        hostessNeighbours = List.copyOf(hostessNeighbours);
        adderPoisonPlayers = List.copyOf(adderPoisonPlayers);
        adderKillPlayers = List.copyOf(adderKillPlayers);
        observedLunaticDecisions = List.copyOf(observedLunaticDecisions);
        knownLunaticPlayers = List.copyOf(knownLunaticPlayers);
    }

    public static RolePrivateState empty() {
        return new RolePrivateState(List.of(), List.of(), -1, List.of(), List.of(), List.of(),
            List.of(), List.of(), List.of());
    }
}
