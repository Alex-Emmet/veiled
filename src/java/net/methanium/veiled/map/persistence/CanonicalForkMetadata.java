package net.methanium.veiled.map.persistence;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.spatial.NamedLocation;
import net.methanium.veiled.map.spatial.SpatialMetadata;

public final class CanonicalForkMetadata {
    private CanonicalForkMetadata() {}

    public static MapDefinition create(String name, MapDefinition source, PathSourceRepository.View rows,
            IoCancellation cancellation) throws IOException {
        var expected = LegacySourceReader.destinations(source);
        Map<UUID, UUID> identities = new HashMap<>();
        for (var destination : expected) {
            var exact = rows.destination(destination.id());
            if (exact.isPresent()) {
                if (destination.destinationKind() != exact.get().destinationKind()
                        || !destination.target().target().equals(exact.get().target().target())) {
                    throw new IOException("Fork metadata differs from its canonical destination");
                }
                identities.put(destination.id(), destination.id());
            }
        }
        var allowance = new PathSourceRepository.Allowance(256, 1024 * 1024, 512);
        new PathSourceScan<>(rows.revision(), rows::destinations, allowance).visitRows(cancellation::check, candidate -> {
            for (var destination : expected) {
                if (destination.id().equals(identities.get(destination.id()))) continue;
                if (destination.id().equals(candidate.id()) || destination.destinationKind() == candidate.destinationKind()
                        && destination.target().target().equals(candidate.target().target())
                        && destination.presentation().equals(candidate.presentation())) {
                    UUID previous = identities.putIfAbsent(destination.id(), candidate.id());
                    if (previous != null && !previous.equals(candidate.id())) throw new IOException("Ambiguous fork destination identity");
                }
            }
        });
        for (var destination : expected) {
            if (!identities.containsKey(destination.id())) throw new IOException("Fork metadata destination is missing from canonical source");
        }
        var slots = new java.util.ArrayList<PlayerSlot>();
        for (int i = 0; i < source.playerSlots().size(); i++) {
            var slot = source.playerSlots().get(i);
            slots.add(new PlayerSlot(bind(source, "home/" + i, slot.house(), identities), slot.meetingSeat(), slot.rowId()));
        }
        var executions = new java.util.ArrayList<PositionRegion>();
        for (int i = 0; i < source.executionPositions().size(); i++) {
            executions.add(bind(source, "execution/" + i, source.executionPositions().get(i), identities));
        }
        var locations = source.spatial().locations().stream().map(location -> new NamedLocation(location.id(), location.labelKey(),
            bind(source, "location/" + location.id(), location.target(), identities))).toList();
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, name, source.displayName(), name, source.playArea(),
            source.verticalBounds(), bind(source, "day-spawn", source.daySpawn(), identities), slots, executions,
            source.gameDefaults(), 1, bind(source, "meeting-area", source.meetingArea(), identities), source.cartography(), 1,
            source.kind(), new SpatialMetadata(locations, source.spatial().triggerVolumes()), source.panorama(),
            PathNetworkDefinition.EMPTY, source.boundaryCompilerVersion());
    }

    private static PositionRegion bind(MapDefinition source, String key, PositionRegion region, Map<UUID, UUID> identities) {
        if (region == null) return null;
        UUID original = LegacySourceReader.destinationId(source.id(), key, region);
        return new PositionRegion(region.target(), java.util.Objects.requireNonNull(identities.get(original)));
    }
}
