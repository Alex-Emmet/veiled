package net.methanium.veiled.server.lobby.bootstrap;

import static net.methanium.veiled.server.lobby.bootstrap.DeploymentApplicability.APPLICABLE;
import static net.methanium.veiled.server.lobby.bootstrap.DeploymentApplicability.NOT_APPLICABLE;
import static net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyOwnership.Enrollment.DECOMMISSIONED;
import static net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyOwnership.Enrollment.ENROLLED;
import static net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyOwnership.Enrollment.UNENROLLED;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

final class DeploymentApplicabilityTest {
    @Test
    void privateRoomsAndOrdinaryIntegratedSavesSkipPublicDeployment() {
        assertEquals(NOT_APPLICABLE, DeploymentApplicability.resolve(true, true, UNENROLLED));
        assertEquals(NOT_APPLICABLE, DeploymentApplicability.resolve(false, false, UNENROLLED));
    }

    @Test
    void enrolledSavesAndDedicatedServersUsePublicDeploymentUnlessDecommissioned() {
        assertEquals(APPLICABLE, DeploymentApplicability.resolve(false, false, ENROLLED));
        assertEquals(APPLICABLE, DeploymentApplicability.resolve(false, true, UNENROLLED));
        assertEquals(NOT_APPLICABLE, DeploymentApplicability.resolve(false, true, DECOMMISSIONED));
    }
}
