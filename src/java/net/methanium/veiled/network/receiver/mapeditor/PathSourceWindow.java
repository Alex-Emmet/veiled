package net.methanium.veiled.network.receiver.mapeditor;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.PathSourceRepository.Allowance;
import net.methanium.veiled.map.persistence.PathSourceRepository.Configuration;
import net.methanium.veiled.map.persistence.PathSourceRepository.Destination;
import net.methanium.veiled.map.persistence.PathSourceRepository.Kind;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.persistence.PathSourceScan;
import net.methanium.veiled.network.codec.cartography.PathSourceRows;
import net.methanium.veiled.network.payload.cartography.AuthoredPathWindowProtocol;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Page;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Request;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Status;

final class PathSourceWindow {
    private static final int ROWS = PathSourceWindowProtocol.ROWS_PER_QUERY;
    private static final Allowance ALLOWANCE = new Allowance(ROWS, ROWS * 256L, ROWS * 2);
    private static final int LINKS = PathSourceWindowProtocol.LINKS_PER_QUERY;
    private static final Allowance LINK_ALLOWANCE = new Allowance(LINKS, LINKS * 2_048L, LINKS * 16);

    private PathSourceWindow() {}

    static Page read(View source, Request request) throws IOException {
        if (source.revision().ordinal() != request.revision()) return Page.failed(request, Status.STALE);

        if ((request.kind() == PathSourceWindowProtocol.Kind.CELL_LINKS || request.kind() == PathSourceWindowProtocol.Kind.INCIDENT)
                && !source.routingPolicy().permitsPhysicalFallback()) {
            return new Page(request, Status.READY, request.after(), true, PathSourceRows.encode(List.of()));
        }

        var rows = new ArrayList<PathSourceRows.Change>();
        long after = request.after();
        long through = after;
        boolean exhausted = true;
        var revision = source.revision();
        switch (request.kind()) {
            case CELL -> {
                var page = PathSourceScan.checkedPage(revision, after, ALLOWANCE, source.points(request.cell(), after, ALLOWANCE));
                through = page.scannedThrough();
                exhausted = page.exhausted();
                for (var point : page.values()) rows.add(row(new PathSourceRows.Point(point)));
            }
            case CELL_LINKS -> {
                var page = PathSourceScan.checkedPage(revision, after, LINK_ALLOWANCE,
                    source.links(request.cell(), after, LINK_ALLOWANCE));
                through = page.scannedThrough();
                exhausted = page.exhausted();
                var endpoints = new LinkedHashMap<UUID, PathPoint>();
                for (var link : page.values()) {
                    endpoints.put(link.from().id(), link.from());
                    endpoints.put(link.to().id(), link.to());
                    rows.add(row(new PathSourceRows.Link(link.link())));
                }
                for (var point : endpoints.values()) rows.add(row(new PathSourceRows.Point(point)));
            }
            case POINT -> {
                source.point(request.object()).ifPresent(point -> rows.add(row(new PathSourceRows.Point(point))));
            }
            case INCIDENT -> {
                var page = PathSourceScan.checkedPage(revision, after, ALLOWANCE, source.incidentLinks(request.object(), after, ALLOWANCE));
                through = page.scannedThrough();
                exhausted = page.exhausted();
                var endpoints = new LinkedHashSet<UUID>();
                for (var link : page.values()) {
                    endpoints.add(link.fromId());
                    endpoints.add(link.toId());
                    rows.add(row(new PathSourceRows.Link(link)));
                }
                for (var id : endpoints) {
                    var point = source.point(id).orElseThrow(() -> new IOException("Missing endpoint " + id));
                    rows.add(row(new PathSourceRows.Point(point)));
                }
            }
            case POLICY -> {
                var target = appendExplicitPolicy(source, request.object(), rows);
                if (target != null) {
                    var page = PathSourceScan.checkedPage(revision, after, ALLOWANCE,
                        source.approaches(target.id(), after, ALLOWANCE));
                    through = page.scannedThrough();
                    exhausted = page.exhausted();
                    var representative = page.values().isEmpty() ? null : page.values().getFirst();
                    PathPoint representativePoint = null;
                    for (var approach : page.values()) {
                        var point = source.point(approach.pointId()).orElse(null);
                        if (point == null) {
                            representative = approach;
                            representativePoint = null;
                            break;
                        }
                        if (representativePoint == null) representativePoint = point;
                    }
                    if (representative != null) {
                        rows.add(row(new PathSourceRows.Approval(target.id().toString(), representative.pointId())));
                        if (representativePoint != null) rows.add(row(new PathSourceRows.Point(representativePoint)));
                    }
                }
            }
            case APPROACHES -> {
                var page = PathSourceScan.checkedPage(revision, after, ALLOWANCE, source.approaches(request.object(), after, ALLOWANCE));
                through = page.scannedThrough();
                exhausted = page.exhausted();
                var target = appendExplicitPolicy(source, request.object(), rows);
                if (target != null) {
                    for (var approach : page.values()) {
                        rows.add(row(new PathSourceRows.Approval(target.id().toString(), approach.pointId())));
                        source.point(approach.pointId()).ifPresent(point -> rows.add(row(new PathSourceRows.Point(point))));
                    }
                }
            }
        }
        return new Page(request, Status.READY, through, exhausted, PathSourceRows.encode(rows));
    }

    static AuthoredPathWindowProtocol.Page read(View source, AuthoredPathWindowProtocol.Request request) throws IOException {
        if (source.revision().ordinal() != request.revision()) return AuthoredPathWindowProtocol.Page.failed(request, Status.STALE);
        int limit = AuthoredPathWindowProtocol.ROWS;
        long after = request.after();
        var rows = new Allowance(limit, limit * 512L, limit * 2);
        var cells = new Allowance(limit, limit * 2048L, limit * 16);
        var page = switch (request.query()) {
            case SECTIONS -> source.sections(request.cell(), after, cells);
            case ENTRIES -> source.entries(request.cell(), after, cells);
            case CORRIDORS -> source.authored(Kind.CORRIDOR, request.owner(), after, rows);
            case CONTROLS -> source.authored(Kind.CONTROL, request.owner(), after, rows);
            case GATES -> source.authored(Kind.GATE, request.owner(), after, rows);
            case BINDINGS -> source.authored(Kind.ENTRY_BINDING, request.owner(), after, rows);
        };
        var checked = PathSourceScan.checkedPage(source.revision(), after, request.cell() == null ? rows : cells, page);
        return new AuthoredPathWindowProtocol.Page(request, Status.READY, checked.scannedThrough(), checked.exhausted(), checked.values());
    }

    private static Destination appendExplicitPolicy(View source, UUID destination, List<PathSourceRows.Change> rows) {
        var target = source.destination(destination).orElse(null);
        var policy = source.policy(destination).orElse(null);
        if (target == null || policy == null || policy.configuration() != Configuration.EXPLICIT) return null;
        rows.add(row(new PathSourceRows.Policy(DestinationKey.of(target.target()), target.id())));
        return target;
    }

    private static PathSourceRows.Change row(PathSourceRows.Row row) {
        return new PathSourceRows.Change(row, false);
    }
}
