package net.methanium.veiled.tutorial;

import java.util.UUID;
import net.methanium.veiled.spatial.SpatialContextId;

public sealed interface TutorialEvidence {
    UUID playerId();
    SpatialContextId contextId();
    long membershipEpoch();
    record EnteredRegion(UUID playerId, SpatialContextId contextId, long membershipEpoch, String regionId) implements TutorialEvidence {}
    record AcceptedInteraction(UUID playerId, SpatialContextId contextId, long membershipEpoch, String interactionId, String actionId) implements TutorialEvidence {}
    record ObservedScreen(UUID playerId, SpatialContextId contextId, long membershipEpoch, String screenId) implements TutorialEvidence {}
}
