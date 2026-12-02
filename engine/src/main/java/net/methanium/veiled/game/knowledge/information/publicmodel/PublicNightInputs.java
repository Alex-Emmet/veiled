package net.methanium.veiled.game.knowledge.information.publicmodel;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public record PublicNightInputs(int round, int previousResolvedRound, List<UUID> seats, Set<UUID> victims,
        Set<UUID> aliveBeforeNight, Set<UUID> aliveBeforePreviousNight, List<UUID> daytimeVictims,
        List<Execution> executions, Map<UUID, UUID> moonchildChoices, Set<UUID> flohCompliant, int plagueInterval,
        Set<String> targetingRoles) {
    public PublicNightInputs {
        seats = List.copyOf(seats);
        victims = Set.copyOf(victims);
        aliveBeforeNight = Set.copyOf(aliveBeforeNight);
        aliveBeforePreviousNight = Set.copyOf(aliveBeforePreviousNight);
        daytimeVictims = List.copyOf(daytimeVictims);
        executions = List.copyOf(executions);
        moonchildChoices = Map.copyOf(moonchildChoices);
        flohCompliant = Set.copyOf(flohCompliant);
        targetingRoles = Set.copyOf(targetingRoles);
    }

    public record Execution(UUID victim, List<UUID> countedVoters) {
        public Execution {
            countedVoters = List.copyOf(countedVoters);
        }
    }
}
