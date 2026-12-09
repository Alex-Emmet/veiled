package net.methanium.veiled.client.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.BackendChoice;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.BackendPreference;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.OriginMove;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.UnavailableReason;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.NavigationRoutingPolicy;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class ClientNavigationPlanTest {
    private static final PositionRegion REGION = new PositionRegion(1, 64, 2, 0, 0, 2);
    private static final PositionRegion KEYED_REGION = new PositionRegion(REGION.target(), new UUID(0, 1));

    @Test
    void strictPolicySelectsOnlyTheCertifiedAuthoredBackendEvenDuringPhysicalRetry() {
        var strict = NavigationRoutingPolicy.AUTHORED_REQUIRED;
        var physicalRetry = BackendPreference.PHYSICAL_COMPATIBILITY;
        int proof = PagedNavigationFile.CORRIDOR_ENVELOPE_FORMAT;
        assertEquals(new BackendChoice.Unavailable(UnavailableReason.INCOMPATIBLE_ARTIFACT),
            ClientNavigationPlan.chooseBackend(strict, physicalRetry, true, PagedNavigationFile.FORMAT_VERSION, KEYED_REGION));
        assertEquals(new BackendChoice.Unavailable(UnavailableReason.INCOMPATIBLE_ARTIFACT),
            ClientNavigationPlan.chooseBackend(strict, physicalRetry, true, PagedNavigationFile.NODE_GATE_PROOF_FORMAT, KEYED_REGION));
        assertEquals(new BackendChoice.Unavailable(UnavailableReason.MISSING_NETWORK),
            ClientNavigationPlan.chooseBackend(strict, physicalRetry, false, proof, KEYED_REGION));
        assertEquals(new BackendChoice.Unavailable(UnavailableReason.MISSING_DESTINATION_IDENTITY),
            ClientNavigationPlan.chooseBackend(strict, physicalRetry, true, proof, REGION));
        for (var preference : BackendPreference.values()) {
            assertEquals(new BackendChoice.Road(DestinationKey.authored(KEYED_REGION)),
                ClientNavigationPlan.chooseBackend(strict, preference, true, proof, KEYED_REGION));
        }
    }

    @Test
    void aShortMoveRequiresFreshStrictAttachment() {
        var origin = new Vec3(1.5, 64, 2.5);
        var sidestep = origin.add(0, 0, .125);
        assertFalse(ClientNavigationPlan.initialOriginMoved(NavigationRoutingPolicy.AUTHORED_REQUIRED, origin, origin));
        assertTrue(ClientNavigationPlan.initialOriginMoved(NavigationRoutingPolicy.AUTHORED_REQUIRED, origin, sidestep));
        assertFalse(ClientNavigationPlan.initialOriginMoved(NavigationRoutingPolicy.LEGACY_PREFERRED, origin, sidestep));
        assertTrue(ClientNavigationPlan.initialOriginMoved(NavigationRoutingPolicy.LEGACY_PREFERRED, origin, origin.add(0, 0, 5)));
    }

    @Test
    void movingWhilePlanningRebuildsOnlyTheAttachmentInsteadOfFallingBack() {
        var origin = new Vec3(1.5, 64, 2.5);
        var far = origin.add(0, 0, 5);
        var legacy = NavigationRoutingPolicy.LEGACY_PREFERRED;
        assertEquals(OriginMove.RESTART_ATTACHMENT, ClientNavigationPlan.originMove(legacy, false, origin, far));
        assertEquals(OriginMove.REBASE_PHYSICAL, ClientNavigationPlan.originMove(legacy, true, origin, far));
        assertEquals(OriginMove.NONE, ClientNavigationPlan.originMove(legacy, false, origin, origin.add(0, 0, .125)));
        assertEquals(OriginMove.RESTART_ATTACHMENT, ClientNavigationPlan.originMove(NavigationRoutingPolicy.AUTHORED_REQUIRED,
            false, origin, origin.add(0, 0, .125)));
    }

    @Test
    void legacyPreferenceUsesTheArtifactDestinationFormatAndPermitsPhysicalRetry() {
        var legacy = NavigationRoutingPolicy.LEGACY_PREFERRED;
        var authored = BackendPreference.AUTHORED;
        int stable = PagedNavigationFile.FORMAT_VERSION;
        assertEquals(new BackendChoice.Road(DestinationKey.authored(KEYED_REGION)),
            ClientNavigationPlan.chooseBackend(legacy, authored, true, stable, KEYED_REGION));
        assertEquals(new BackendChoice.Road(DestinationKey.of(REGION)),
            ClientNavigationPlan.chooseBackend(legacy, authored, true, PagedNavigationFile.SHARDED_ROUTED_FORMAT, REGION));
        assertEquals(new BackendChoice.Ordinary(),
            ClientNavigationPlan.chooseBackend(legacy, authored, true, stable, REGION));
        assertEquals(new BackendChoice.Ordinary(),
            ClientNavigationPlan.chooseBackend(legacy, authored, false, stable, KEYED_REGION));
        assertEquals(new BackendChoice.Ordinary(),
            ClientNavigationPlan.chooseBackend(legacy, BackendPreference.PHYSICAL_COMPATIBILITY, true, stable, KEYED_REGION));
    }
}
