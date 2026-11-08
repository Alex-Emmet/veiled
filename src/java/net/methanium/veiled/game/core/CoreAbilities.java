package net.methanium.veiled.game.core;

public final class CoreAbilities {
    private static boolean initialized;

    private CoreAbilities() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;
        CoreInformationAbilities.startInformation();
        CoreInformationAbilities.nightlyInformation();
        CoreActionAbilities.nightlyEvents();
        CoreActionAbilities.dayActions();
        CoreActionAbilities.nightActions();
        CoreEventAbilities.eventAbilities();
        CoreExpandedInformationAbilities.initialize();
        CoreExpandedActionAbilities.initialize();
        CoreAdditionalRoleAbilities.initialize();
        CoreNextRoleAbilities.initialize();
        CoreProposedRoleAbilities.initialize();
        CoreSelectedRoleAbilities.initialize();
        CoreSupplementalRoles.abilities();
        CoreRoleCapabilities.initialize();
    }
}
