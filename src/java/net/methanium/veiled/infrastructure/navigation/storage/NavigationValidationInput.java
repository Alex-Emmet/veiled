package net.methanium.veiled.infrastructure.navigation.storage;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.navigation.direction.DirectionFile;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathDefinitionDigest;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.spatial.SpatialDestinations;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;

public record NavigationValidationInput(List<PositionRegion> destinations, PathNetworkDefinition paths,
        BoundaryGeometryContract boundary, Map<UUID, DestinationKey> objectKeys) {
    public NavigationValidationInput {
        destinations = destinations.stream().filter(Objects::nonNull).toList();
        Objects.requireNonNull(paths);
        Objects.requireNonNull(boundary);
        objectKeys = Map.copyOf(objectKeys);
    }

    public NavigationValidationInput(List<PositionRegion> destinations, PathNetworkDefinition paths) {
        this(destinations, paths, BoundaryGeometryContract.V1, Map.of());
    }

    public static NavigationValidationInput from(MapDefinition map) {
        var destinations = LegacySourceReader.destinations(map);
        var keys = new HashMap<UUID, DestinationKey>();
        for (var destination : destinations) keys.put(destination.id(), DestinationKey.of(destination.target()));
        return new NavigationValidationInput(SpatialDestinations.required(map),
            map.paths(), map.boundaryContract(), keys);
    }

    public String compilationFingerprint() {
        var encoded = String.join("\n", DirectionFile.SEMANTICS, DirectionFile.MOVEMENT_PROFILE,
            Integer.toString(boundary.compilerVersion()), Double.toHexString(boundary.maxCircleInwardError()),
            Integer.toString(boundary.maxCircleSides()), Integer.toString(boundary.maxPolygonOutsideCells()),
            Double.toHexString(boundary.contactSkin()), Integer.toString(boundary.maxContactIterations()));
        var hash = PackageHashes.sha256Digest();
        hash.update(encoded.getBytes(StandardCharsets.US_ASCII));
        for (var binding : paths.destinationBindings()) {
            if (binding.objectId() == null) continue;

            var target = objectKeys.get(binding.objectId());
            String entry = "\n" + binding.objectId() + ":" + (target == null ? "" : target.digest());
            hash.update(entry.getBytes(StandardCharsets.US_ASCII));
        }
        return java.util.HexFormat.of().formatHex(hash.digest());
    }

    public String pathDigest() { return PathDefinitionDigest.of(paths); }
    public boolean hasPaths() { return paths.hasAuthoredIntent(); }
}
