package net.methanium.veiled.game.content.core.abilities.information;

import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.knowledge.information.domain.InformationDomain;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.synergy.RoleCapabilities;
import net.methanium.veiled.game.content.role.synergy.RoleCapability;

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
