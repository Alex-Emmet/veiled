package net.methanium.veiled.network.view;

import net.methanium.veiled.map.spatial.NamedLocation;
import net.methanium.veiled.map.spatial.SpatialMetadata;

public record LobbyDestinationView(String id, String labelKey) {
    public LobbyDestinationView {
        SpatialMetadata.requireId(id);
        NamedLocation.requireLabelKey(labelKey);
    }
}
