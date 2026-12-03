package net.methanium.veiled.map.persistence;

import net.methanium.veiled.infrastructure.world.api.PublicationWorlds.SealedEditorWorld;
import net.methanium.veiled.map.authoring.MapDraftState;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;

public record SealedEditorSnapshot(MapSaveRequest request, MapDraftState savedState, ImmutableMapPublication publication,
        CartographyReadLease cartography, SealedEditorWorld world) {
    public SealedEditorSnapshot {
        if ((world == null) != publication.reusesArtifacts()) {
            throw new IllegalArgumentException("Only a verified reuse publication may omit the captured world");
        }
    }
}
