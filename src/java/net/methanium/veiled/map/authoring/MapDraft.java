package net.methanium.veiled.map.authoring;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.map.navigation.PathDestinationBinding;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.spatial.NamedLocation;
import net.methanium.veiled.map.spatial.SpatialDestinations;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.map.spatial.TriggerVolume;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;

public final class MapDraft {
    private final String id;
    private final MapKind kind;
    private SpatialMetadata spatial = SpatialMetadata.EMPTY;
    private PathNetworkDefinition paths = PathNetworkDefinition.EMPTY;
    private String displayName;
    private String worldTemplateId;
    private PlayArea playArea;
    private VerticalPlayBounds verticalBounds = new VerticalPlayBounds(-10, 10);
    private GameConfig gameDefaults;
    private PositionRegion daySpawn;
    private PositionRegion meetingArea;
    private CartographyDefinition cartography;
    private net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef panorama;
    private final List<PlayerSlot> playerSlots = new ArrayList<>();
    private Integer boundaryCompilerVersion;
    private final List<PositionRegion> executionPositions = new ArrayList<>();

    public MapDraft(String id, String displayName, String worldTemplateId, PlayArea playArea) {
        this(id, displayName, worldTemplateId, playArea, GameConfigs.standard());
    }

    public MapDraft(String id, String displayName, String worldTemplateId, PlayArea playArea,
            PositionRegion daySpawn) {
        this(id, displayName, worldTemplateId, playArea, GameConfigs.standard());
        this.daySpawn = daySpawn;
        verticalBounds = VerticalPlayBounds.aroundPositions(daySpawn, null, List.of(), List.of());
    }

    private MapDraft(String id, String displayName, String worldTemplateId, PlayArea playArea,
            GameConfig gameDefaults) {
        this(id, displayName, worldTemplateId, playArea, gameDefaults, MapKind.MATCH);
    }

    private MapDraft(String id, String displayName, String worldTemplateId, PlayArea playArea,
            GameConfig gameDefaults, MapKind kind) {
        this.id = id;
        this.kind = java.util.Objects.requireNonNull(kind);
        this.displayName = displayName;
        this.worldTemplateId = worldTemplateId;
        this.playArea = playArea;
        this.gameDefaults = gameDefaults;
        boundaryCompilerVersion = kind == MapKind.MATCH ? BoundaryGeometryContract.V2.compilerVersion() : null;
    }

    public static MapDraft from(MapDefinition map) {
        return copyOf(map, map.id(), map.worldTemplateId());
    }

    public static MapDraft fork(String newId, MapDefinition source) {
        var draft = copyOf(source, newId, newId);
        if (source.paths().destinationBindings().stream().anyMatch(binding -> binding.objectId() != null)) {
            draft.identifyForkedDestinations(source.id());
        }
        return draft;
    }

    private static MapDraft copyOf(MapDefinition source, String id, String templateId) {
        MapDraft draft = new MapDraft(id, source.displayName(), templateId,
            source.playArea(), source.gameDefaults(), source.kind());
        draft.spatial = source.spatial();
        draft.paths = source.paths();
        draft.boundaryCompilerVersion = source.boundaryCompilerVersion();
        draft.daySpawn = source.daySpawn();
        draft.verticalBounds = source.verticalBounds();
        draft.meetingArea = source.meetingArea();
        draft.cartography = source.cartography();
        draft.panorama = source.panorama();
        draft.playerSlots.addAll(source.playerSlots());
        draft.executionPositions.addAll(source.executionPositions());
        return draft;
    }

    public String id() { return id; }
    public MapKind kind() { return kind; }
    public SpatialMetadata spatial() { return spatial; }
    public PathNetworkDefinition paths() { return paths; }
    public void setPaths(PathNetworkDefinition value) { paths = java.util.Objects.requireNonNull(value); }

    void resolveLegacyApproaches() {
        if (paths.destinationBindings().stream().noneMatch(binding -> binding.objectId() == null)) return;

        var definition = build(0);
        var objects = LegacySourceReader.destinations(definition);
        var configured = new java.util.HashSet<UUID>();
        for (var binding : paths.destinationBindings()) {
            if (binding.objectId() != null) configured.add(binding.objectId());
        }
        var bindings = new ArrayList<PathDestinationBinding>();
        for (var binding : paths.destinationBindings()) {
            var object = binding.objectId() == null ? SpatialDestinations.resolve(binding, definition, objects) : null;
            bindings.add(object != null && configured.add(object.id())
                ? new PathDestinationBinding(binding.destination(), binding.pointIds(), object.id()) : binding);
        }
        paths = new PathNetworkDefinition(paths.points(), paths.links(), bindings);
    }

    public static MapDraft lobby(String id, String displayName, String worldTemplateId, PlayArea area,
            PositionRegion spawn) {
        var draft = new MapDraft(id, displayName, worldTemplateId, area, GameConfigs.standard(), MapKind.LOBBY);
        draft.daySpawn = spawn;
        draft.verticalBounds = VerticalPlayBounds.aroundPositions(spawn, null, List.of(), List.of());
        return draft;
    }

    public void putLocation(NamedLocation value) {
        var locations = new ArrayList<>(spatial.locations());
        int index = java.util.stream.IntStream.range(0, locations.size())
            .filter(i -> locations.get(i).id().equals(value.id())).findFirst().orElse(-1);
        var previous = index < 0 ? null : locations.get(index).target();
        var target = editDestination(previous, value.target(), "location/" + value.id());
        var replacement = new NamedLocation(value.id(), value.labelKey(), target);
        if (index < 0) locations.add(replacement); else locations.set(index, replacement);
        spatial = new SpatialMetadata(locations, spatial.triggerVolumes());
    }

    public void removeLocation(String id) {
        spatial = new SpatialMetadata(spatial.locations().stream().filter(value -> !value.id().equals(id)).toList(), spatial.triggerVolumes());
    }

    public void putTriggerVolume(TriggerVolume value) {
        var volumes = new ArrayList<>(spatial.triggerVolumes());
        int index = java.util.stream.IntStream.range(0, volumes.size())
            .filter(i -> volumes.get(i).id().equals(value.id())).findFirst().orElse(-1);
        if (index < 0) volumes.add(value); else volumes.set(index, value);
        spatial = new SpatialMetadata(spatial.locations(), volumes);
    }

    public void removeTriggerVolume(String id) {
        spatial = new SpatialMetadata(spatial.locations(), spatial.triggerVolumes().stream().filter(value -> !value.id().equals(id)).toList());
    }
    public String displayName() { return displayName; }
    public String worldTemplateId() { return worldTemplateId; }
    public PlayArea playArea() { return playArea; }
    public VerticalPlayBounds verticalBounds() { return verticalBounds; }
    public void setVerticalBounds(VerticalPlayBounds value) { verticalBounds = java.util.Objects.requireNonNull(value); }
    public void expandVerticalBoundsFor(PositionRegion region) {
        if (region != null) verticalBounds = verticalBounds.expandedTo(region.y());
    }
    public GameConfig gameDefaults() { return gameDefaults; }
    public void setGameDefaults(GameConfig value) { requireMatch(); gameDefaults = value; }
    public PositionRegion daySpawn() { return daySpawn; }
    public PositionRegion meetingArea() { return meetingArea; }
    public CartographyDefinition cartography() { return cartography; }
    public void setCartography(CartographyDefinition value) { cartography = value; }
    public net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef panorama() { return panorama; }
    public void setPanorama(net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef value) { panorama = value; }
    public List<PlayerSlot> playerSlots() { return List.copyOf(playerSlots); }
    public List<PositionRegion> executionPositions() { return List.copyOf(executionPositions); }
    public MapDraftState snapshot() {
        return new MapDraftState(displayName, playArea, verticalBounds, daySpawn, playerSlots, executionPositions,
            gameDefaults, meetingArea, cartography, kind, spatial, panorama, paths, boundaryCompilerVersion);
    }

    public MapDraft isolatedCopy() {
        MapDraft copy = new MapDraft(
            id,
            displayName,
            worldTemplateId,
            playArea,
            gameDefaults,
            kind
        );
        copy.restore(snapshot());
        return copy;
    }

    public void restore(MapDraftState state) {
        if (state.kind() != kind) throw new IllegalArgumentException("Cannot change workspace map kind");
        boundaryCompilerVersion = state.boundaryCompilerVersion();
        spatial = state.spatial();
        paths = state.paths();
        displayName = state.displayName();
        playArea = state.playArea();
        verticalBounds = state.verticalBounds();
        daySpawn = state.daySpawn();
        meetingArea = state.meetingArea();
        cartography = state.cartography();
        panorama = state.panorama();
        gameDefaults = state.gameDefaults();
        playerSlots.clear();
        playerSlots.addAll(state.playerSlots());
        executionPositions.clear();
        executionPositions.addAll(state.executionPositions());
    }
    public void setDisplayName(String value) { displayName = value; }
    public void setPlayArea(PlayArea value) { playArea = value; }
    public void setDaySpawn(PositionRegion value) {
        daySpawn = editDestination(daySpawn, value, "day-spawn");
    }
    public void setMeetingArea(PositionRegion value) {
        requireMatch();
        meetingArea = editDestination(meetingArea, value, "meeting-area");
    }
    public void addPlayerSlot() {
        requireMatch();
        playerSlots.add(new PlayerSlot(null, null, UUID.randomUUID()));
    }
    public void insertPlayerSlot(int index) {
        requireMatch();
        if (index < 0 || index > playerSlots.size()) throw new IllegalArgumentException("Slot index out of range: " + index);
        identifyHomes();
        playerSlots.add(index, new PlayerSlot(null, null, UUID.randomUUID()));
    }
    public void swapPlayerSlots(int first, int second) {
        requireMatch();
        requireIndex(playerSlots, first);
        requireIndex(playerSlots, second);
        if (first == second) return;

        identifyHomes();
        java.util.Collections.swap(playerSlots, first, second);
    }
    public void removePlayerSlot(int index) {
        requireMatch();
        requireIndex(playerSlots, index);
        identifyHomes();
        playerSlots.remove(index);
    }
    public void setSlotHouse(int index, PositionRegion value) {
        requireMatch();
        PlayerSlot old = playerSlots.get(requireIndex(playerSlots, index));
        playerSlots.set(index, new PlayerSlot(editDestination(old.house(), value, "home/" + index),
            old.meetingSeat(), old.rowId()));
    }
    public void setSlotMeetingSeat(int index, PositionRegion value) {
        requireMatch();
        PlayerSlot old = playerSlots.get(requireIndex(playerSlots, index));
        playerSlots.set(index, new PlayerSlot(old.house(), value, old.rowId()));
    }
    public void moveSlot(int from, int to) {
        requireMatch();
        requireIndex(playerSlots, from);
        if (to < 0 || to >= playerSlots.size()) throw new IllegalArgumentException("Slot index out of range: " + to);
        if (from == to) return;

        identifyHomes();
        PlayerSlot value = playerSlots.remove(from);
        playerSlots.add(to, value);
    }
    public void addExecutionPosition(PositionRegion value) {
        requireMatch();
        executionPositions.add(editDestination(null, value, "execution/" + executionPositions.size()));
    }
    public void setExecutionPosition(int index, PositionRegion value) {
        requireMatch();
        var previous = executionPositions.get(requireIndex(executionPositions, index));
        executionPositions.set(index, editDestination(previous, value, "execution/" + index));
    }
    public void removeExecutionPosition(int index) {
        requireMatch();
        requireIndex(executionPositions, index);
        for (int i = index + 1; i < executionPositions.size(); i++) {
            var region = executionPositions.get(i);
            executionPositions.set(i, identifyDestination(region, id, "execution/" + i));
        }
        executionPositions.remove(index);
    }
    public void clearExecutionPositions() { requireMatch(); executionPositions.clear(); }

    private void identifyForkedDestinations(String sourceId) {
        daySpawn = identifyDestination(daySpawn, sourceId, "day-spawn");
        meetingArea = identifyDestination(meetingArea, sourceId, "meeting-area");
        identifyHomes(sourceId);
        for (int i = 0; i < executionPositions.size(); i++) {
            executionPositions.set(i, identifyDestination(executionPositions.get(i), sourceId, "execution/" + i));
        }
        var locations = spatial.locations().stream().map(location -> {
            var target = identifyDestination(location.target(), sourceId, "location/" + location.id());
            return new NamedLocation(location.id(), location.labelKey(), target);
        }).toList();
        spatial = new SpatialMetadata(locations, spatial.triggerVolumes());
    }

    private void identifyHomes() { identifyHomes(id); }

    private void identifyHomes(String mapId) {
        for (int i = 0; i < playerSlots.size(); i++) {
            var slot = playerSlots.get(i);
            var house = identifyDestination(slot.house(), mapId, "home/" + i);
            if (house != slot.house()) playerSlots.set(i, new PlayerSlot(house, slot.meetingSeat(), slot.rowId()));
        }
    }

    private PositionRegion editDestination(PositionRegion previous, PositionRegion value, String key) {
        if (value == null) return null;

        UUID objectId = previous == null ? UUID.randomUUID() : identifyDestination(previous, id, key).objectId();
        return objectId.equals(value.objectId()) ? value : new PositionRegion(value.target(), objectId);
    }

    private static PositionRegion identifyDestination(PositionRegion region, String mapId, String key) {
        if (region == null || region.objectId() != null) return region;

        var id = LegacySourceReader.destinationId(mapId, key, region);
        return new PositionRegion(region.target(), id);
    }

    private static int requireIndex(List<?> values, int index) {
        if (index < 0 || index >= values.size()) throw new IllegalArgumentException("Position index out of range: " + index);
        return index;
    }

    private void requireMatch() {
        if (kind != MapKind.MATCH) throw new IllegalStateException("Match metadata is not available for a lobby");
    }

    public MapDefinition build(long revision) {
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, displayName, worldTemplateId, playArea, verticalBounds,
            daySpawn, playerSlots, executionPositions, gameDefaults, revision, meetingArea, cartography, revision, kind, spatial, panorama, paths, boundaryCompilerVersion);
    }

    public void migrateBoundaryV2() {
        if (kind != MapKind.MATCH || !boundaryContract().equals(BoundaryGeometryContract.V1))
            throw new IllegalArgumentException("Boundary migration requires a V1 match draft");
        boundaryCompilerVersion = BoundaryGeometryContract.V2.compilerVersion();
    }

    public BoundaryGeometryContract boundaryContract() {
        return boundaryCompilerVersion == null ? BoundaryGeometryContract.V1 : BoundaryGeometryContract.V2;
    }

    public MapDefinition build() { return build(0L); }
}
