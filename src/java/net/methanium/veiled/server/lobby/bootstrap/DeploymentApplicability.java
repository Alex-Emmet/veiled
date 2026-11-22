package net.methanium.veiled.server.lobby.bootstrap;

enum DeploymentApplicability {
    APPLICABLE, NOT_APPLICABLE;

    static DeploymentApplicability resolve(boolean managedPrivate, boolean dedicated,
            PrimaryLobbyOwnership.Enrollment enrollment) {
        if (managedPrivate || enrollment == PrimaryLobbyOwnership.Enrollment.DECOMMISSIONED) return NOT_APPLICABLE;
        return dedicated || enrollment == PrimaryLobbyOwnership.Enrollment.ENROLLED ? APPLICABLE : NOT_APPLICABLE;
    }
}
