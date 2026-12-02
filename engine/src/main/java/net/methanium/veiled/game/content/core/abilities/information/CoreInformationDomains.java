package net.methanium.veiled.game.content.core.abilities.information;

import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.publicmodel.*;

import net.methanium.veiled.game.mechanics.action.resolution.ResolutionContext;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomain;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomains;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicRosterPossibilities;

public final class CoreInformationDomains {
    private CoreInformationDomains() {}

    public static InformationDomain empath(ResolutionContext context, int neighborSlots) {
        return InformationDomains.integers(PublicRosterPossibilities.possibleEmpathCounts(context.session(), neighborSlots));
    }

    public static InformationDomain oracle(ResolutionContext context) {
        return InformationDomains.integers(PublicRosterPossibilities.possibleOracleCounts(context.session()));
    }

    public static InformationDomain clockmaker(ResolutionContext context) {
        return InformationDomains.integers(PublicRosterPossibilities.possibleClockmakerDistances(context.session()));
    }

}
