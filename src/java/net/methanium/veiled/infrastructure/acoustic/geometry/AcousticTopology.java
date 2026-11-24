package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.infrastructure.acoustic.access.PortalRoomIndex;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.storage.StagedNavigationArtifact;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.HashMap;
import java.util.function.Consumer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.methanium.veiled.map.model.position.PositionRegion;

public final class AcousticTopology implements AcousticGeometryView, AutoCloseable {
    private static final long PAGE_CACHE_BYTES = 8L * 1024 * 1024;
    private record Pages(PagedAcousticFile source, PagedAcousticView view, Path staging) implements AutoCloseable {
        @Override public void close() throws IOException {
            try (source) {
                if (staging != null) Files.deleteIfExists(staging);
            }
        }
    }

    private final Pages pages;
    private final AcousticGrid grid;
    private final AcousticBounds bounds;
    private final NightRoomIndex nightRooms;
    private final List<BlockPos> roomBorders;
    private final List<PortalDescriptor> portals;
    private final Map<Long, PortalDescriptor> portalsByPos;
    private final Map<Long, List<PortalDescriptor>> portalsByChunk;
    private final PublishedAcousticGeometry publishedGeometry;
    private final PortalRoomIndex portalRooms;
    private final NavigationGraph navigation;
    private final StagedNavigationArtifact stagedNavigation;
    private final boolean navigationRequired;
    private final boolean matchTemplateRequired;

    public AcousticTopology(AcousticGrid grid, NightRoomIndex nightRooms,
            List<BlockPos> roomBorders, List<PortalDescriptor> portals) {
        this(grid, nightRooms, roomBorders, portals, () -> {});
    }

    AcousticTopology(AcousticGrid grid, NightRoomIndex nightRooms,
            List<BlockPos> roomBorders, List<PortalDescriptor> portals, Runnable checkpoint) {
        this.grid = Objects.requireNonNull(grid);
        pages = null;
        bounds = AcousticBounds.from(grid);
        grid.seal();
        this.nightRooms = Objects.requireNonNull(nightRooms);
        this.roomBorders = List.copyOf(roomBorders);
        this.portals = List.copyOf(portals);
        var lookup = new HashMap<Long, PortalDescriptor>();
        var chunks = new HashMap<Long, List<PortalDescriptor>>();
        for (var portal : this.portals) {
            checkpoint.run();
            var pos = portal.position();
            if (lookup.putIfAbsent(pos.asLong(), portal) != null)
                throw new IllegalArgumentException("Duplicate acoustic portal at " + pos);
            chunks.computeIfAbsent(ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4), ignored -> new ArrayList<>()).add(portal);
        }
        chunks.replaceAll((chunk, values) -> {
            checkpoint.run();
            return List.copyOf(values);
        });
        portalsByPos = Map.copyOf(lookup);
        portalsByChunk = Map.copyOf(chunks);
        publishedGeometry = new PublishedAcousticGeometry(grid, portals, true, checkpoint);
        portalRooms = new PortalRoomIndex(this, checkpoint);
        navigation = null;
        stagedNavigation = null;
        navigationRequired = false;
        matchTemplateRequired = false;
    }

    private AcousticTopology(AcousticTopology source, NavigationGraph navigation, StagedNavigationArtifact stagedNavigation,
            boolean navigationRequired, boolean matchTemplateRequired) {
        pages = source.pages;
        grid = source.grid; bounds = source.bounds; nightRooms = source.nightRooms; roomBorders = source.roomBorders;
        portals = source.portals; portalsByPos = source.portalsByPos; publishedGeometry = source.publishedGeometry;
        portalsByChunk = source.portalsByChunk; portalRooms = source.portalRooms;
        this.navigation = navigation;
        this.stagedNavigation = stagedNavigation;
        this.navigationRequired = navigationRequired;
        this.matchTemplateRequired = matchTemplateRequired;
    }

    public AcousticTopology(PagedAcousticFile source, Path staging) {
        var descriptor = source.descriptor();
        pages = new Pages(source, new PagedAcousticView(source, PAGE_CACHE_BYTES, PAGE_CACHE_BYTES), staging);
        bounds = descriptor.bounds();
        grid = null;
        nightRooms = null;
        publishedGeometry = null;
        navigation = null;
        stagedNavigation = null;
        navigationRequired = descriptor.requiresNavigation();
        matchTemplateRequired = descriptor.requiresMatchTemplate();
        roomBorders = List.of();
        portals = List.of();
        portalsByPos = Map.of();
        portalsByChunk = Map.of();
        portalRooms = new PortalRoomIndex(this);
    }

    public boolean paged() { return pages != null; }
    public Path stagedAcoustics() { return pages == null ? null : pages.staging(); }
    public long residentAllowance() { return paged() ? 2 * PAGE_CACHE_BYTES : 0; }
    public long estimatedMetadataBytes() {
        return paged() ? 256L
            : grid.cellCount() * (long) (Byte.BYTES + Integer.BYTES) + portals.size() * 160L + roomBorders.size() * 32L;
    }

    public boolean pageResident(AcousticPageKey key) { return !paged() || pages.view().resident(key); }
    public void loadPage(AcousticPageKey key) throws IOException { if (paged()) pages.view().load(key); }
    public long pageCount() { return pages.source().descriptor().pageCount(); }
    public AcousticTopologyPage page(long ordinal) throws IOException { return pages.source().readPage(ordinal); }

    @Override
    public void close() throws IOException {
        if (pages != null) pages.close();
    }

    public AcousticTopology requiringMatchTemplate() {
        return new AcousticTopology(this, navigation, stagedNavigation, navigationRequired, true);
    }
    public boolean requiresMatchTemplate() { return matchTemplateRequired; }
    public AcousticTopology withNavigation(NavigationGraph graph) {
        return new AcousticTopology(this, Objects.requireNonNull(graph), null, true, matchTemplateRequired);
    }
    public AcousticTopology withStagedNavigation(StagedNavigationArtifact artifact) {
        return new AcousticTopology(this, null, Objects.requireNonNull(artifact), true, matchTemplateRequired);
    }
    AcousticTopology requiringNavigation() {
        return new AcousticTopology(this, navigation, stagedNavigation, true, matchTemplateRequired);
    }
    public boolean requiresNavigation() { return navigationRequired; }
    public boolean hasNavigationOutput() { return navigation != null || stagedNavigation != null; }
    public NavigationGraph navigation() { return navigation; }
    public StagedNavigationArtifact stagedNavigation() { return stagedNavigation; }

    @Override
    public AcousticBounds bounds() { return bounds; }

    @Override
    public Sample sampleAt(BlockPos pos) {
        if (paged()) return pages.view().sampleAt(pos);
        int index = grid.index(pos);
        var type = grid.typeAt(index);
        return Ready.of(type, type == AcousticCellType.PORTAL ? publishedGeometry.portalAt(index) : null);
    }

    @Override
    public Sample sampleOnWorker(BlockPos pos) {
        return paged() ? pages.view().sampleOnWorker(pos) : sampleAt(pos);
    }

    @Override
    public RoomMembership lookupRoom(BlockPos pos) {
        if (paged()) return pages.view().lookupRoom(pos);
        var room = roomAt(pos);
        return room == null ? KnownRoom.NONE : new KnownRoom(room);
    }

    @Override
    public Crossing publishedCrossing(BlockPos from, BlockPos to, Direction direction) {
        if (paged()) return AcousticGeometryView.super.publishedCrossing(from, to, direction);
        return publishedGeometry.canCross(grid.index(from), grid.index(to), direction) ? Crossing.OPEN : Crossing.CLOSED;
    }

    public AcousticRoomId roomAt(BlockPos pos) {
        if (!paged()) return nightRooms.roomAt(pos);
        return lookupRoom(pos) instanceof KnownRoom known ? known.room() : null;
    }
    public AcousticRoomId roomOnWorker(BlockPos pos) {
        if (!paged()) return roomAt(pos);
        return ((KnownRoom) pages.view().lookupRoomOnWorker(pos)).room();
    }
    public AcousticCellType typeAt(BlockPos pos) {
        return sampleAt(pos) instanceof Ready ready ? ready.type() : null;
    }
    public AcousticGrid grid() { return grid; }
    public NightRoomIndex nightRooms() { return nightRooms; }
    public List<PortalDescriptor> portals() {
        if (!paged()) return portals;
        var descriptors = new ArrayList<PortalDescriptor>();
        forEachPortal(() -> {}, descriptors::add);
        return List.copyOf(descriptors);
    }

    public void forEachPortal(Runnable checkpoint, Consumer<PortalDescriptor> consume) {
        if (!paged()) {
            for (var portal : portals) {
                checkpoint.run();
                consume.accept(portal);
            }
            return;
        }

        forEachPage(checkpoint, page -> page.forEachPortal(consume));
    }

    public List<PortalDescriptor> portalsInChunkOnWorker(long chunk) throws IOException {
        if (!paged()) return portalsByChunk.getOrDefault(chunk, List.of());
        return pages.source().readChunkPortals(ChunkPos.getX(chunk), ChunkPos.getZ(chunk));
    }

    public PortalDescriptor portalAt(BlockPos pos) {
        if (!paged()) return portalsByPos.get(pos.asLong());
        return sampleAt(pos) instanceof Ready ready ? ready.portal() : null;
    }

    public PortalDescriptor portalOnWorker(BlockPos pos) {
        return sampleOnWorker(pos) instanceof Ready ready ? ready.portal() : null;
    }

    public PortalRoomIndex portalRooms() { return portalRooms; }
    public PublishedAcousticGeometry publishedGeometry() { return publishedGeometry; }
    public List<BlockPos> roomBorderPositions() {
        if (!paged()) return roomBorders;
        var borders = new ArrayList<BlockPos>();
        forEachPublishedBorder(() -> {}, borders::add);
        return List.copyOf(borders);
    }

    public void forEachPublishedBorder(Runnable checkpoint, Consumer<BlockPos> consume) {
        if (!paged()) {
            for (var border : roomBorders) {
                checkpoint.run();
                consume.accept(border);
            }
            return;
        }

        forEachPage(checkpoint, page -> {
            for (int local = 0; local < AcousticPageKey.CELL_COUNT; local++) {
                if (page.typeAt(local) == AcousticCellType.ROOM_BORDER) consume.accept(page.key().position(local));
            }
        });
    }

    private void forEachPage(Runnable checkpoint, Consumer<AcousticTopologyPage> consume) {
        try {
            for (long ordinal = 0; ordinal < pageCount(); ordinal++) {
                checkpoint.run();
                consume.accept(page(ordinal));
            }
        } catch (IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
    }
    public AcousticRoomId locateRoom(PositionRegion house) {
        return roomOnWorker(BlockPos.containing(house.x(), house.y(), house.z()));
    }
}
