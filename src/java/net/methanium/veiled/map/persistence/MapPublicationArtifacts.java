package net.methanium.veiled.map.persistence;

import java.util.EnumMap;
import java.util.Map;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.map.publication.PublicationRepository.Compatibility;

record MapPublicationArtifacts(Map<ArtifactKind, Compatibility> required, Map<ArtifactKind, Compatibility> optional) {
    static MapPublicationArtifacts forMap(MapDefinition definition, Compatibility world, Compatibility acoustic,
            boolean navigationRequired, Compatibility navigation) {
        var required = new EnumMap<ArtifactKind, Compatibility>(ArtifactKind.class);
        var optional = new EnumMap<ArtifactKind, Compatibility>(ArtifactKind.class);
        required.put(ArtifactKind.MAP_DEFINITION, MapDefinitionPublication.compatibility(definition));
        required.put(ArtifactKind.MATCH_TEMPLATE, world);
        required.put(ArtifactKind.ACOUSTIC, acoustic);
        if (navigationRequired) required.put(ArtifactKind.NAVIGATION, navigation);
        else if (navigation != null) optional.put(ArtifactKind.NAVIGATION, navigation);
        return new MapPublicationArtifacts(required, optional);
    }
}
