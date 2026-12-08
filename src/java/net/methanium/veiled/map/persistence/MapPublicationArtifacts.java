package net.methanium.veiled.map.persistence;

import java.util.EnumMap;
import java.util.Map;
import net.methanium.veiled.infrastructure.world.compilation.RuntimePreparationPublication;
import net.methanium.veiled.infrastructure.world.template.PublishedWorldSnapshot;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.publication.OpticalPublication;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.publication.PublicationRepository.Digest;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.map.publication.PublicationRepository.Compatibility;

record MapPublicationArtifacts(Map<ArtifactKind, Compatibility> required, Map<ArtifactKind, Compatibility> optional) {
    void requestAuthoredOptical(PublicationRepository repository, MapDefinition map, Digest snapshot) {
        if (map.kind() != MapKind.MATCH || !repository.supports(ArtifactKind.OPTICAL)
                || !PublishedWorldSnapshot.sealedCompatibility(map.worldTemplateId(), map.artifactRevision(), snapshot)
                    .equals(required.get(ArtifactKind.MATCH_TEMPLATE))) return;
        var compatibility = OpticalPublication.compatibility(map, snapshot);
        if (compatibility != null) optional.put(ArtifactKind.OPTICAL, compatibility);
    }

    static MapPublicationArtifacts forMap(MapDefinition definition, Compatibility world, Compatibility acoustic,
            boolean navigationRequired, Compatibility navigation, Digest preparationSnapshot) {
        var required = new EnumMap<ArtifactKind, Compatibility>(ArtifactKind.class);
        var optional = new EnumMap<ArtifactKind, Compatibility>(ArtifactKind.class);
        required.put(ArtifactKind.MAP_DEFINITION, MapDefinitionPublication.compatibility(definition));
        required.put(ArtifactKind.MATCH_TEMPLATE, world);
        required.put(ArtifactKind.ACOUSTIC, acoustic);
        if (navigationRequired) required.put(ArtifactKind.NAVIGATION, navigation);
        else if (navigation != null) optional.put(ArtifactKind.NAVIGATION, navigation);
        if (preparationSnapshot != null) {
            required.put(ArtifactKind.RUNTIME_PREP,
                RuntimePreparationPublication.compatibility(definition, preparationSnapshot, acoustic));
        }
        return new MapPublicationArtifacts(required, optional);
    }
}
