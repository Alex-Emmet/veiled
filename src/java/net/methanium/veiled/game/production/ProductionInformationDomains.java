package net.methanium.veiled.game.production;

import net.methanium.veiled.game.action.ResolutionContext;
import net.methanium.veiled.game.information.InformationDomain;
import net.methanium.veiled.game.information.InformationDomains;
import net.methanium.veiled.game.information.PublicRosterPossibilities;

public final class ProductionInformationDomains {
    private ProductionInformationDomains() {}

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
