package net.methanium.veiled.game.core;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.information.InformationDomain;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.role.synergy.RoleCapabilities;
import net.methanium.veiled.game.role.synergy.RoleCapability;

public final class BellkeeperInformationDomains {
    private BellkeeperInformationDomains() {}

    public static InformationDomain forNight(int selectedRound, Set<UUID> neighbours) {
        return (session, request) -> {
            if (neighbours.isEmpty()) {
                return List.of(InformationValue.yesNo(false));
            }

            boolean possibleBadTargeting = session.possibleRoleIds().stream()
                .map(session.content()::role)
                .anyMatch(role -> role.team() == Team.BAD
                    && RoleCapabilities.has(role, session.content(), RoleCapability.SELECTS_NIGHT_TARGETS));

            var candidates = new LinkedHashSet<InformationValue>();
            candidates.add(request.mechanicalValue());
            candidates.add(InformationValue.yesNo(false));
            if (possibleBadTargeting) candidates.add(InformationValue.yesNo(true));
            return List.copyOf(candidates);
        };
    }
}
