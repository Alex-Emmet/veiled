package net.methanium.veiled.client.editor.navigation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.map.navigation.PathDestinationBinding;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.client.editor.navigation.PathEditorGeometry.DestinationStatus;
import net.methanium.veiled.map.persistence.PathLinkCell;
import net.methanium.veiled.map.persistence.PathSourceRepository.Cell;
import net.methanium.veiled.map.persistence.PathSourceRepository.Destination;
import net.methanium.veiled.map.persistence.PathSourceRepository.PositionedLink;
import net.methanium.veiled.network.codec.cartography.PathSourceRows;
import net.methanium.veiled.network.payload.cartography.AuthoredPathWindowProtocol;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Kind;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Page;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Request;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Status;
import net.minecraft.world.phys.Vec3;

final class ClientPathWindow {
    private static final int CELL_ROWS = 864;
    private static final int LINK_ROWS = 576;
    private static final int APPROACH_ROWS = 240;
    private static final int NEARBY_INCIDENT_POINTS = 16;
    private static final int NEARBY_POLICIES = 32;
    private static final int CELL_PAGE_ROWS = PathSourceWindowProtocol.ROWS_PER_QUERY;
    private static final int CELL_LINK_PAGE_ROWS = 3 * PathSourceWindowProtocol.LINKS_PER_QUERY;
    private static final int MAX_PAGE_ROWS = CELL_PAGE_ROWS * 2 + 1;
    private static final long RETRY_NANOS = TimeUnit.SECONDS.toNanos(2);

    private static final class Scan {
        private final List<PathSourceRows.Row> rows = new ArrayList<>();
        private final long start;
        private long through;
        private boolean received;
        private boolean exhausted;
        private DestinationStatus status = DestinationStatus.UNKNOWN;

        Scan() {
            this(-1, false);
        }

        Scan(long start, boolean exhausted) {
            this.start = start;
            through = start;
            this.exhausted = exhausted;
            received = exhausted;
        }
    }

    private final UUID session;
    private final long revision;
    private final ClientAuthoredPathWindow authored;
    private final Map<Cell, Scan> cells = new LinkedHashMap<>();
    // One crossing page per cell bounds the number of retained endpoint descriptors.
    private final Map<Cell, Scan> cellLinks = new LinkedHashMap<>();
    private final Map<UUID, Scan> incidents = new LinkedHashMap<>();
    private final Map<UUID, Scan> policies = new LinkedHashMap<>();
    private Scan focusedPoint = new Scan();
    private Scan approaches = new Scan();
    private Scan projectedApproaches;
    private long approachPageStart = -1;
    private Cell center;
    private UUID point;
    private UUID destination;
    private Vec3 incidentAnchor;
    private Vec3 policyAnchor;
    private List<Destination> policyDestinations = List.of();
    private Request request;
    private boolean authoredTurn;
    private long retryAt;
    private int attempts;
    private boolean failed;
    private boolean dirty;
    private boolean installed;
    private boolean changingPointPage;

    ClientPathWindow(UUID session, long revision, ClientPathWindow previous) {
        this.session = session;
        this.revision = revision;
        authored = new ClientAuthoredPathWindow(session, revision);
        if (previous != null && session.equals(previous.session)) {
            previous.cells.forEach((cell, scan) -> cells.put(cell, new Scan(scan.start, false)));
            previous.cellLinks.forEach((cell, scan) -> cellLinks.put(cell, new Scan(scan.start, false)));
            destination = previous.destination;
            approachPageStart = previous.approachPageStart;
            approaches = new Scan(approachPageStart, false);
        }
    }

    void tick(Vec3 position, UUID selectedPoint, UUID inspectedDestination, List<Destination> destinations, boolean showAuthored) {
        if (failed || !ClientPlayNetworking.canSend(Request.TYPE)) return;

        updatePolicies(position, destinations, inspectedDestination);
        updateInterest(position, selectedPoint, inspectedDestination);
        if (showAuthored) authored.locate(center, position, cells.keySet());
        else authored.clear();
        // Legacy and authored windows share one server request slot.
        if (request == null && (authored.pending() || installed && authoredTurn)) {
            authoredTurn = false;
            if (authored.tick()) return;
        }
        if (request == null) {
            request = nextRequest();
            attempts = 0;
            retryAt = 0;
        }
        if (request == null) {
            if (installed) authored.tick();
            return;
        }
        if (System.nanoTime() < retryAt) return;
        if (++attempts > 3) {
            if (request.kind() == Kind.POLICY) {
                scan(request).exhausted = true;
                request = null;
            } else {
                failed = true;
            }
            return;
        }
        retryAt = System.nanoTime() + RETRY_NANOS;
        authoredTurn = true;
        ClientPlayNetworking.send(request);
    }

    void clearAuthored() {
        authored.clear();
    }

    void accept(AuthoredPathWindowProtocol.Page page) {
        authored.accept(page);
    }

    List<ClientAuthoredPathWindow.Bounds> authoredBounds(Vec3 position) {
        return authored.bounds(position);
    }

    private void updatePolicies(Vec3 position, List<Destination> destinations, UUID inspectedDestination) {
        if (policyAnchor != null && policyAnchor.distanceToSqr(position) < 16 && policyDestinations == destinations
                && Objects.equals(destination, inspectedDestination)) return;

        policyAnchor = position;
        policyDestinations = destinations;
        var nearby = new LinkedHashSet<UUID>();
        if (inspectedDestination != null) nearby.add(inspectedDestination);
        destinations.stream()
            .filter(value -> !value.id().equals(inspectedDestination) && distance(position, value) <= 72 * 72)
            .sorted(Comparator.comparingDouble(value -> distance(position, value)))
            .limit(NEARBY_POLICIES - nearby.size()).map(Destination::id).forEach(nearby::add);
        policies.keySet().retainAll(nearby);
        for (var id : nearby) policies.putIfAbsent(id, new Scan());
    }

    private static double distance(Vec3 position, Destination destination) {
        var target = destination.target();
        return position.distanceToSqr(target.x(), target.y(), target.z());
    }

    private void updateInterest(Vec3 position, UUID selectedPoint, UUID inspectedDestination) {
        if (!Objects.equals(point, selectedPoint)) {
            point = selectedPoint;
            focusedPoint = new Scan();
            incidentAnchor = null;
            dirty = true;
        }
        if (!Objects.equals(destination, inspectedDestination)) {
            destination = inspectedDestination;
            approaches = new Scan();
            approachPageStart = -1;
            dirty = true;
        }

        var cell = Cell.containing(position.x, position.y, position.z);
        if (!cell.equals(center)) {
            center = cell;
            var nearby = new ArrayList<Cell>();
            for (long x = cell.x() - 1; x <= cell.x() + 1; x++) {
                for (long y = cell.y() - 1; y <= cell.y() + 1; y++) {
                    for (long z = cell.z() - 1; z <= cell.z() + 1; z++) nearby.add(new Cell(x, y, z));
                }
            }
            nearby.sort(Comparator.comparingLong(candidate -> cellDistance(candidate, cell)));
            dirty |= retainCells(cells, nearby);
            dirty |= retainCells(cellLinks, nearby);
            incidentAnchor = null;
        }

        if (incidentAnchor == null || incidentAnchor.distanceToSqr(position) >= 1) {
            incidentAnchor = position;
            var closest = cells.values().stream().flatMap(scan -> scan.rows.stream()).map(PathSourceRows.Point.class::cast)
                .map(PathSourceRows.Point::point).sorted(Comparator.comparingDouble(candidate ->
                    position.distanceToSqr(candidate.x(), candidate.y(), candidate.z())))
                .limit(NEARBY_INCIDENT_POINTS).map(PathPoint::id).toList();
            dirty |= incidents.keySet().removeIf(id -> !id.equals(point) && !closest.contains(id));
            if (point != null) incidents.putIfAbsent(point, new Scan());
            for (var id : closest) incidents.putIfAbsent(id, new Scan());
        }
        if (request != null && scan(request) == null) request = null;
    }

    private static long cellDistance(Cell candidate, Cell center) {
        return Math.abs(candidate.x() - center.x()) + Math.abs(candidate.y() - center.y())
            + Math.abs(candidate.z() - center.z());
    }

    private static boolean retainCells(Map<Cell, Scan> scans, List<Cell> nearby) {
        var retained = new LinkedHashMap<Cell, Scan>();
        for (var candidate : nearby) retained.put(candidate, scans.getOrDefault(candidate, new Scan()));
        boolean evicted = scans.keySet().removeIf(candidate -> !retained.containsKey(candidate));
        scans.clear();
        scans.putAll(retained);
        return evicted;
    }

    void changePointPage(boolean restart) {
        if (!installed || changingPointPage || !restart && cells.values().stream().allMatch(scan -> scan.exhausted)
                && cellLinks.values().stream().allMatch(scan -> scan.exhausted)) return;

        if (request != null && (request.kind() == Kind.CELL || request.kind() == Kind.CELL_LINKS)) request = null;
        advanceCells(cells, restart);
        cellLinks.replaceAll((cell, previous) -> restart ? new Scan() : previous.exhausted ? previous : new Scan(previous.through, false));
        incidentAnchor = null;
        changingPointPage = true;
        dirty = true;
    }

    private static void advanceCells(Map<Cell, Scan> scans, boolean restart) {
        if (restart || scans.values().stream().anyMatch(scan -> !scan.exhausted)) {
            scans.replaceAll((cell, previous) -> restart ? new Scan() : new Scan(previous.through, previous.exhausted));
        }
    }

    boolean changingPointPage() { return changingPointPage; }

    private Request nextRequest() {
        if (point != null && !focusedPoint.exhausted) return new Request(session, revision, Kind.POINT, null, point, -1);
        if (destination != null && !approaches.exhausted && approaches.rows.size() + MAX_PAGE_ROWS <= APPROACH_ROWS) {
            return new Request(session, revision, Kind.APPROACHES, null, destination, approaches.through);
        }

        var nextCellLink = cellLinks.entrySet().stream().filter(entry -> !entry.getValue().received).findFirst().orElse(null);
        if (nextCellLink != null) {
            return new Request(session, revision, Kind.CELL_LINKS, nextCellLink.getKey(), null, nextCellLink.getValue().through);
        }
        var nextCell = cells.entrySet().stream().filter(entry -> !entry.getValue().received).findFirst().orElse(null);
        if (nextCell != null && rowCount(cells) + CELL_PAGE_ROWS <= CELL_ROWS) {
            return new Request(session, revision, Kind.CELL, nextCell.getKey(), null, nextCell.getValue().through);
        }
        var nextIncident = incidents.entrySet().stream().filter(entry -> !entry.getValue().exhausted)
            .min(Comparator.comparingLong(entry -> entry.getValue().through)).orElse(null);
        if (nextIncident != null && rowCount(incidents) + MAX_PAGE_ROWS <= LINK_ROWS) {
            return new Request(session, revision, Kind.INCIDENT, null, nextIncident.getKey(), nextIncident.getValue().through);
        }
        nextCell = cells.entrySet().stream().filter(entry -> !entry.getValue().exhausted)
            .min(Comparator.comparingLong(entry -> entry.getValue().through)).orElse(null);
        if (nextCell != null && rowCount(cells) + CELL_PAGE_ROWS <= CELL_ROWS) {
            return new Request(session, revision, Kind.CELL, nextCell.getKey(), null, nextCell.getValue().through);
        }
        var nextPolicy = policies.entrySet().stream().filter(entry -> !entry.getValue().exhausted)
            .min(Comparator.comparingLong(entry -> entry.getValue().through)).orElse(null);
        if (!changingPointPage && installed && nextPolicy != null) {
            return new Request(session, revision, Kind.POLICY, null, nextPolicy.getKey(), nextPolicy.getValue().through);
        }
        if (installed && !changingPointPage) {
            var empty = cellLinks.entrySet().stream().filter(entry -> !entry.getValue().exhausted && entry.getValue().rows.isEmpty())
                .min(Comparator.comparingLong(entry -> entry.getValue().through)).orElse(null);
            if (empty != null) return new Request(session, revision, Kind.CELL_LINKS, empty.getKey(), null, empty.getValue().through);
        }
        return null;
    }

    private static int rowCount(Map<?, Scan> scans) {
        return scans.values().stream().mapToInt(scan -> scan.rows.size()).sum();
    }

    private Scan scan(Request key) {
        return switch (key.kind()) {
            case CELL -> cells.get(key.cell());
            case CELL_LINKS -> cellLinks.get(key.cell());
            case POINT -> Objects.equals(key.object(), point) ? focusedPoint : null;
            case INCIDENT -> incidents.get(key.object());
            case APPROACHES -> Objects.equals(key.object(), destination) ? approaches : null;
            case POLICY -> policies.get(key.object());
        };
    }

    void accept(Page page) {
        if (!page.request().equals(request)) return;
        if (page.status() == Status.UNAVAILABLE) return;

        var target = scan(request);
        request = null;
        if (target == null) return;
        if (page.status() == Status.STALE) {
            failed = true;
            return;
        }

        try {
            int limit = switch (page.request().kind()) {
                case CELL -> CELL_PAGE_ROWS;
                case CELL_LINKS -> CELL_LINK_PAGE_ROWS;
                case POINT -> 1;
                case POLICY -> 3;
                case INCIDENT, APPROACHES -> MAX_PAGE_ROWS;
            };
            var rows = PathSourceRows.decode(page.bytes(), limit);
            var validated = new ArrayList<PathSourceRows.Row>();
            for (var change : rows) {
                if (change.remove() || !belongs(page.request(), change.row())) {
                    throw new IllegalArgumentException("Source row outside the editor query");
                }
                validated.add(change.row());
            }
            if (page.request().kind() == Kind.CELL_LINKS) verifyCellLinks(page.request().cell(), validated);
            if (!validated.isEmpty() && page.request().kind() == Kind.CELL) incidentAnchor = null;
            if (page.request().kind() == Kind.POLICY) {
                if (validated.isEmpty()) target.status = DestinationStatus.AUTOMATIC;
                else if (validated.stream().anyMatch(PathSourceRows.Approval.class::isInstance)) {
                    target.status = validated.stream().anyMatch(PathSourceRows.Point.class::isInstance)
                        ? DestinationStatus.EXPLICIT : DestinationStatus.BROKEN;
                } else if (page.exhausted() && target.status == DestinationStatus.UNKNOWN) {
                    target.status = DestinationStatus.BROKEN;
                }
            } else {
                target.rows.addAll(validated);
            }
            target.through = page.through();
            target.exhausted = page.exhausted() || target.status == DestinationStatus.BROKEN;
            target.received = true;
            dirty |= page.request().kind() != Kind.POLICY && (!validated.isEmpty() || !installed);
        } catch (RuntimeException invalid) {
            failed = true;
        }
    }

    private static void verifyCellLinks(Cell cell, List<PathSourceRows.Row> rows) {
        var points = new LinkedHashMap<UUID, PathPoint>();
        var links = new LinkedHashMap<UUID, PathLink>();
        for (var row : rows) {
            switch (row) {
                case PathSourceRows.Point(var point) -> points.put(point.id(), point);
                case PathSourceRows.Link(var link) -> links.put(link.id(), link);
                default -> throw new IllegalArgumentException("Unexpected cell link row");
            }
        }
        var used = new LinkedHashSet<UUID>();
        for (var link : links.values()) {
            var from = points.get(link.fromId());
            var to = points.get(link.toId());
            if (from == null || to == null || !PathLinkCell.intersects(cell, new PositionedLink(link, from, to))) {
                throw new IllegalArgumentException("Invalid cell link");
            }
            used.add(from.id());
            used.add(to.id());
        }
        if (links.size() > PathSourceWindowProtocol.LINKS_PER_QUERY || links.size() + points.size() != rows.size()
                || used.size() != points.size()) throw new IllegalArgumentException("Invalid cell link page");
    }

    private static boolean belongs(Request request, PathSourceRows.Row row) {
        return switch (request.kind()) {
            case CELL -> row instanceof PathSourceRows.Point(var point) && request.cell().equals(Cell.containing(point));
            case CELL_LINKS -> row instanceof PathSourceRows.Point || row instanceof PathSourceRows.Link;
            case POINT -> row instanceof PathSourceRows.Point(var point) && request.object().equals(point.id());
            case INCIDENT -> row instanceof PathSourceRows.Point
                || row instanceof PathSourceRows.Link(var link) && link.touches(request.object());
            case APPROACHES, POLICY -> row instanceof PathSourceRows.Point
                || row instanceof PathSourceRows.Policy policy && request.object().equals(policy.objectId())
                || row instanceof PathSourceRows.Approval approval && request.object().toString().equals(approval.identity());
        };
    }

    PathNetworkDefinition takeProjection() {
        if (failed || !dirty || point != null && !focusedPoint.received
                || cells.values().stream().noneMatch(scan -> scan.received)
                || (!installed || changingPointPage) && (request != null || nextRequest() != null)) return null;

        dirty = false;
        var rows = new ArrayList<PathSourceRows.Row>();
        for (var cell : cells.values()) rows.addAll(cell.rows);
        for (var scan : cellLinks.values()) rows.addAll(scan.rows);
        for (var incident : incidents.values()) rows.addAll(incident.rows);
        rows.addAll(focusedPoint.rows);
        rows.addAll(approaches.rows);
        var points = new LinkedHashMap<UUID, PathPoint>();
        var links = new LinkedHashMap<UUID, PathLink>();
        var approvals = new LinkedHashSet<UUID>();
        PathSourceRows.Policy policy = null;
        for (var row : rows) {
            switch (row) {
                case PathSourceRows.Point(var value) -> points.put(value.id(), value);
                case PathSourceRows.Link(var value) -> links.put(value.id(), value);
                case PathSourceRows.Policy value -> policy = value;
                case PathSourceRows.Approval(var identity, var approved) -> approvals.add(approved);
            }
        }
        var bindings = policy == null ? List.<PathDestinationBinding>of()
            : List.of(new PathDestinationBinding(policy.destination(), List.copyOf(approvals), policy.objectId()));
        try {
            var result = new PathNetworkDefinition(List.copyOf(points.values()), List.copyOf(links.values()), bindings);
            installed = true;
            changingPointPage = false;
            projectedApproaches = approaches;
            return result;
        } catch (IllegalArgumentException invalid) {
            failed = true;
            return null;
        }
    }

    boolean failed() {
        return failed;
    }

    DestinationStatus destinationStatus(UUID id) {
        var scan = policies.get(id);
        return scan == null ? DestinationStatus.UNKNOWN : scan.status;
    }

    boolean hasAnotherApproachPage(UUID id) {
        return hasDestination(id) && (!approaches.exhausted || approachPageStart != -1);
    }

    void advanceApproachPage(UUID id) {
        if (!hasAnotherApproachPage(id)) return;
        if (request != null && request.kind() == Kind.APPROACHES) request = null;
        approachPageStart = approaches.exhausted ? -1 : approaches.through;
        approaches = new Scan(approachPageStart, false);
        dirty = true;
    }

    boolean hasDestination(UUID id) {
        return id != null && Objects.equals(destination, id) && projectedApproaches == approaches && approaches.received;
    }
}
