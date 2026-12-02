package net.methanium.veiled.map.model;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;

import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;

import java.util.List;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import java.util.Objects;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef;

public record MapDefinition(
    int schemaVersion,
    String id,
    String displayName,
    String worldTemplateId,
    PlayArea playArea,
    VerticalPlayBounds verticalBounds,
    PositionRegion daySpawn,
    List<PlayerSlot> playerSlots,
    List<PositionRegion> executionPositions,
    GameConfig gameDefaults,
    long revision,
    PositionRegion meetingArea,
    CartographyDefinition cartography,
    long artifactRevision,
    MapKind kind,
    SpatialMetadata spatial,
    MapPanoramaRef panorama,
    PathNetworkDefinition paths,
    Integer boundaryCompilerVersion
) {
    public static final int PATH_SOURCE_SCHEMA = 10;
    public static final int CURRENT_SCHEMA = 11;
    public static final int CARTOGRAPHY_ARCHIVE_SCHEMA = CartographyArchiveRef.MAP_SCHEMA;
    public static final int HISTORICAL_SCHEMA = 9;

    public static boolean supportsInstalledSchema(long schema) {
        return schema == HISTORICAL_SCHEMA || schema == PATH_SOURCE_SCHEMA
            || schema == CURRENT_SCHEMA || schema == CARTOGRAPHY_ARCHIVE_SCHEMA;
    }

    public MapDefinition(
            int schemaVersion, String id, String displayName, String worldTemplateId,
            PlayArea playArea, VerticalPlayBounds verticalBounds,
            PositionRegion daySpawn, List<PlayerSlot> playerSlots, List<PositionRegion> executionPositions,
            GameConfig gameDefaults, long revision, PositionRegion meetingArea,
            CartographyDefinition cartography, long artifactRevision,
            MapKind kind, SpatialMetadata spatial, MapPanoramaRef panorama, PathNetworkDefinition paths) {
        this(schemaVersion, id, displayName, worldTemplateId, playArea, verticalBounds, daySpawn, playerSlots,
            executionPositions, gameDefaults, revision, meetingArea, cartography, artifactRevision, kind, spatial, panorama, paths, null);
    }

    public MapDefinition(int schemaVersion, String id, String displayName, String worldTemplateId,
            PlayArea playArea, VerticalPlayBounds verticalBounds, PositionRegion daySpawn,
            List<PlayerSlot> playerSlots, List<PositionRegion> executionPositions, GameConfig gameDefaults,
            long revision, PositionRegion meetingArea, CartographyDefinition cartography, long artifactRevision,
            MapKind kind, SpatialMetadata spatial) {
        this(schemaVersion, id, displayName, worldTemplateId, playArea, verticalBounds, daySpawn, playerSlots,
            executionPositions, gameDefaults, revision, meetingArea, cartography, artifactRevision, kind, spatial, null, PathNetworkDefinition.EMPTY);
    }

    public MapDefinition(int schemaVersion, String id, String displayName, String worldTemplateId,
            PlayArea playArea, VerticalPlayBounds verticalBounds, PositionRegion daySpawn,
            List<PlayerSlot> playerSlots, List<PositionRegion> executionPositions, GameConfig gameDefaults,
            long revision, PositionRegion meetingArea, CartographyDefinition cartography, long artifactRevision) {
        this(schemaVersion, id, displayName, worldTemplateId, playArea, verticalBounds, daySpawn,
            playerSlots, executionPositions, gameDefaults, revision, meetingArea, cartography, artifactRevision,
            MapKind.MATCH, SpatialMetadata.EMPTY);
    }

    public MapDefinition(int schemaVersion, String id, String displayName, String worldTemplateId,
            PlayArea playArea, VerticalPlayBounds verticalBounds, PositionRegion daySpawn,
            List<PlayerSlot> playerSlots, List<PositionRegion> executionPositions, GameConfig gameDefaults,
            long revision, PositionRegion meetingArea, CartographyDefinition cartography) {
        this(schemaVersion, id, displayName, worldTemplateId, playArea, verticalBounds, daySpawn,
            playerSlots, executionPositions, gameDefaults, revision, meetingArea, cartography, revision);
    }

    public MapDefinition(int schemaVersion, String id, String displayName, String worldTemplateId,
            PlayArea playArea, VerticalPlayBounds verticalBounds, PositionRegion daySpawn,
            List<PlayerSlot> playerSlots, List<PositionRegion> executionPositions, GameConfig gameDefaults,
            long revision, PositionRegion meetingArea) {
        this(schemaVersion, id, displayName, worldTemplateId, playArea, verticalBounds, daySpawn,
            playerSlots, executionPositions, gameDefaults, revision, meetingArea, null);
    }

    public net.methanium.veiled.game.session.contract.MatchMap matchMap() {
        return new net.methanium.veiled.game.session.contract.MatchMap(playArea, daySpawn, playerSlots,
            executionPositions, meetingArea);
    }

    public boolean hasCartography() { return cartography != null; }
    public boolean hasPanorama() { return panorama != null; }

    public MapDefinition(int schemaVersion, String id, String displayName, String worldTemplateId,
            PlayArea playArea, PositionRegion daySpawn, List<PlayerSlot> playerSlots,
            List<PositionRegion> executionPositions, GameConfig gameDefaults, long revision, PositionRegion meetingArea) {
        this(schemaVersion, id, displayName, worldTemplateId, playArea,
            VerticalPlayBounds.aroundPositions(daySpawn, meetingArea, playerSlots, executionPositions),
            daySpawn, playerSlots, executionPositions, gameDefaults, revision, meetingArea);
    }

    public MapDefinition(int schemaVersion, String id, String displayName, String worldTemplateId,
            PlayArea playArea, PositionRegion daySpawn, List<PlayerSlot> playerSlots,
            List<PositionRegion> executionPositions, GameConfig gameDefaults, long revision) {
        this(schemaVersion, id, displayName, worldTemplateId, playArea, daySpawn, playerSlots,
            executionPositions, gameDefaults, revision, null);
    }

    public MapDefinition {
        Objects.requireNonNull(kind);
        Objects.requireNonNull(spatial);
        Objects.requireNonNull(paths);
        if (Objects.equals(boundaryCompilerVersion, BoundaryGeometryContract.V1.compilerVersion())) boundaryCompilerVersion = null;
        if (boundaryCompilerVersion != null && (!Objects.equals(boundaryCompilerVersion, BoundaryGeometryContract.V2.compilerVersion())
                || kind != MapKind.MATCH))
            throw new IllegalArgumentException("Unsupported map boundary contract");
        // Older documents used the metadata revision for every artifact.
        if (artifactRevision == 0) artifactRevision = revision;
        if (artifactRevision < 0 || artifactRevision > revision) throw new IllegalArgumentException("Invalid map artifact revision");
        var suppliedSlots = playerSlots == null ? List.<PlayerSlot>of() : playerSlots;
        var identifiedSlots = new java.util.ArrayList<PlayerSlot>(suppliedSlots.size());
        var rowIds = new java.util.HashSet<java.util.UUID>();
        for (int index = 0; index < suppliedSlots.size(); index++) {
            var slot = Objects.requireNonNull(suppliedSlots.get(index));
            var rowId = slot.rowId();
            if (rowId == null) {
                rowId = java.util.UUID.nameUUIDFromBytes(("veiled/player-slot/" + id + "/" + index)
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                slot = new PlayerSlot(slot.house(), slot.meetingSeat(), rowId);
            }
            if (!rowIds.add(rowId)) throw new IllegalArgumentException("Duplicate player slot row identity");
            identifiedSlots.add(slot);
        }
        playerSlots = List.copyOf(identifiedSlots);
        executionPositions = List.copyOf(executionPositions == null ? List.of() : executionPositions);
    }

    public MapDefinition withArtifactRevision(long value) {
        return new MapDefinition(schemaVersion, id, displayName, worldTemplateId, playArea, verticalBounds,
            daySpawn, playerSlots, executionPositions, gameDefaults, revision, meetingArea, cartography, value, kind, spatial, panorama, paths, boundaryCompilerVersion);
    }

    public MapDefinition withCartography(CartographyDefinition value) {
        return new MapDefinition(schemaVersion, id, displayName, worldTemplateId, playArea, verticalBounds,
            daySpawn, playerSlots, executionPositions, gameDefaults, revision, meetingArea, value, artifactRevision,
            kind, spatial, panorama, paths, boundaryCompilerVersion);
    }

    public BoundaryGeometryContract boundaryContract() {
        return boundaryCompilerVersion == null ? BoundaryGeometryContract.V1 : BoundaryGeometryContract.V2;
    }

    public boolean sameGeometryAs(MapDefinition other) {
        return other != null && kind == other.kind && boundaryContract().equals(other.boundaryContract()) && paths.equals(other.paths) && sameDestinationsAs(other)
            && java.util.Objects.equals(id, other.id)
            && java.util.Objects.equals(worldTemplateId, other.worldTemplateId)
            && java.util.Objects.equals(playArea, other.playArea)
            && java.util.Objects.equals(verticalBounds, other.verticalBounds)
            && java.util.Objects.equals(daySpawn, other.daySpawn)
            && playerSlots.equals(other.playerSlots) && executionPositions.equals(other.executionPositions)
            && java.util.Objects.equals(meetingArea, other.meetingArea);
    }

    private boolean sameDestinationsAs(MapDefinition other) {
        var locations = spatial.locations();
        var others = other.spatial.locations();
        if (locations.size() != others.size()) return false;
        for (int i = 0; i < locations.size(); i++) {
            if (!locations.get(i).id().equals(others.get(i).id())
                    || !locations.get(i).target().equals(others.get(i).target())) return false;
        }
        return true;
    }

    public int capacity() {
        return playerSlots.size();
    }
}
