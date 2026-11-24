package net.methanium.veiled.infrastructure.navigation.storage;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.PathDefinitionDigest;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.spatial.SpatialDestinations;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;

public record NavigationValidationInput(List<PositionRegion> destinations, PathNetworkDefinition paths,
        BoundaryGeometryContract boundary) {
    public static final double MAX_FINAL_APPROACH_COST = 24;

    public NavigationValidationInput {
        destinations = destinations.stream().filter(Objects::nonNull).toList();
        Objects.requireNonNull(paths);
        Objects.requireNonNull(boundary);
    }

    public NavigationValidationInput(List<PositionRegion> destinations, PathNetworkDefinition paths) {
        this(destinations, paths, BoundaryGeometryContract.V1);
    }

    public static NavigationValidationInput from(MapDefinition map) {
        return new NavigationValidationInput(SpatialDestinations.required(map), map.paths(), map.boundaryContract());
    }

    public String compilationFingerprint() {
        var encoded = String.join("\n", NavigationMetadata.SHARDED_ROUTED_SEMANTICS, NavigationGraph.STANDARD_PLAYER,
            "authored-direction-and-physical-traversal-v1", Double.toHexString(MAX_FINAL_APPROACH_COST),
            Integer.toString(boundary.compilerVersion()), Double.toHexString(boundary.maxCircleInwardError()),
            Integer.toString(boundary.maxCircleSides()), Integer.toString(boundary.maxPolygonOutsideCells()),
            Double.toHexString(boundary.contactSkin()), Integer.toString(boundary.maxContactIterations()));
        return java.util.HexFormat.of().formatHex(PackageHashes.sha256Digest().digest(encoded.getBytes(StandardCharsets.US_ASCII)));
    }

    public String pathDigest() { return PathDefinitionDigest.of(paths); }
    public boolean hasPaths() { return paths.hasAuthoredIntent(); }
}
