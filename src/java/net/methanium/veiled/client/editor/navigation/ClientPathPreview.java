package net.methanium.veiled.client.editor.navigation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.editor.navigation.PathEditorGeometry.Entry;
import net.methanium.veiled.client.editor.navigation.PathEditorGeometry.Node;
import net.methanium.veiled.client.editor.navigation.PathEditorGeometry.PieceKey;
import net.methanium.veiled.client.editor.navigation.PathEditorGeometry.SegmentKey;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Cell;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Piece;
import net.methanium.veiled.map.navigation.PathDefinitionDigest;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPointPlacement;
import net.methanium.veiled.network.payload.cartography.MapEditorPathPreviewPayload;
import net.methanium.veiled.network.payload.cartography.PathPreviewProtocol;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class ClientPathPreview {
    private static final long RETRY_NANOS = TimeUnit.SECONDS.toNanos(2);
    private static final int PAGE_RESIDENT_BYTES = 32 * 1024;
    private static final long RESIDENT_BYTES =
        Math.max(PAGE_RESIDENT_BYTES, Long.getLong("veiled.editor.previewResidentBytes", 64L * 1024 * 1024));
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1), Thread.ofPlatform().daemon().name("Veiled-path-preview").factory(),
        new ThreadPoolExecutor.DiscardOldestPolicy());
    private final LinkedHashMap<Cell, LoadedCell> cells = new LinkedHashMap<>();
    private final HashMap<PieceKey, ResidentPiece> pieces = new HashMap<>();
    private MapEditorPathPreviewPayload manifest;
    private boolean verified;
    private long pages;
    private Load pending;
    private Vec3 anchor;

    private record LoadedPage(List<Piece> pieces, Node geometry) {}
    private record ResidentPiece(Piece piece, int leases) {}

    private static final class LoadedCell {
        final List<LoadedPage> pages = new ArrayList<>();
        long next;
        boolean more = true;
    }

    private static final class Load {
        final PathPreviewProtocol.Request request;
        long retryAt;
        boolean preparing;

        Load(PathPreviewProtocol.Request request) { this.request = request; }
    }

    boolean installed() { return verified; }

    void install(MapEditorPathPreviewPayload next) {
        if (next.equals(manifest)) return;
        clear();
        manifest = next;
        verified = next.repositoryRevision() >= 0;
    }

    void verify(Minecraft client, PathNetworkDefinition source) {
        var expected = manifest;
        if (expected == null || verified) return;
        worker.execute(() -> {
            boolean valid = PathDefinitionDigest.of(source).equals(expected.preview().sourceDigest());
            client.execute(() -> {
                if (manifest != expected) return;
                if (valid) verified = true;
                else clear();
            });
        });
    }

    void tick(Vec3 camera) {
        if (!verified || !ClientPlayNetworking.canSend(PathPreviewProtocol.Request.TYPE)) return;
        if (anchor == null || anchor.distanceToSqr(camera) >= 64) moveWindow(camera);
        if (pending == null && pages < RESIDENT_BYTES / PAGE_RESIDENT_BYTES) {
            var next = cells.entrySet().stream().filter(entry -> entry.getValue().more)
                .min(Comparator.comparingLong(entry -> entry.getValue().next)).orElse(null);
            if (next != null) pending = new Load(new PathPreviewProtocol.Request(manifest.sessionId(), manifest.preview().id(),
                next.getKey(), next.getValue().next));
        }
        if (pending == null || pending.preparing || System.nanoTime() < pending.retryAt) return;
        pending.retryAt = System.nanoTime() + RETRY_NANOS;
        ClientPlayNetworking.send(pending.request);
    }

    boolean loading() {
        return verified && cells.values().stream().anyMatch(cell -> cell.more);
    }

    boolean waitingForMemory() {
        return loading() && pages >= RESIDENT_BYTES / PAGE_RESIDENT_BYTES;
    }

    private void moveWindow(Vec3 camera) {
        anchor = camera;
        var window = new AABB(camera, camera).inflate(2 * PathPointPlacement.RANGE + 8);
        var first = Cell.containing(new Vec3(window.minX, window.minY, window.minZ));
        var last = Cell.containing(new Vec3(window.maxX, window.maxY, window.maxZ));
        cells.entrySet().removeIf(entry -> {
            var cell = entry.getKey();
            if (cell.x() >= first.x() && cell.x() <= last.x()
                    && cell.y() >= first.y() && cell.y() <= last.y()
                    && cell.z() >= first.z() && cell.z() <= last.z()) return false;

            for (var page : entry.getValue().pages) {
                pages--;
                for (var piece : page.pieces()) {
                    pieces.computeIfPresent(key(piece, piece.index()), (unused, retained) ->
                        retained.leases() == 1 ? null : new ResidentPiece(retained.piece(), retained.leases() - 1));
                }
            }
            return true;
        });
        if (pending != null && !cells.containsKey(pending.request.cell())) pending = null;

        var ordered = new ArrayList<Cell>();
        for (int x = first.x(); x <= last.x(); x++) {
            for (int y = first.y(); y <= last.y(); y++) {
                for (int z = first.z(); z <= last.z(); z++) ordered.add(new Cell(x, y, z));
            }
        }
        ordered.sort(Comparator.comparingDouble(cell -> bounds(cell).distanceToSqr(camera)));
        var retained = new HashMap<>(cells);
        cells.clear();
        for (var cell : ordered) {
            var previous = retained.get(cell);
            cells.put(cell, previous == null ? new LoadedCell() : previous);
        }
    }

    void accept(PathPreviewProtocol.Page response, PathEditorGeometry source, Runnable geometryChanged) {
        var load = pending;
        if (load == null || load.preparing || !load.request.equals(response.request())) return;
        load.preparing = true;
        boolean windowed = manifest.repositoryRevision() >= 0;

        var client = Minecraft.getInstance();
        worker.execute(() -> {
            try {
                var page = new LoadedPage(response.page().pieces(), source.compiledPage(response.page().pieces(), windowed));
                client.execute(() -> {
                    if (pending != load) return;
                    try { install(load, page, response.page().more()); }
                    catch (IllegalArgumentException invalid) { clear(); }
                    geometryChanged.run();
                });
            } catch (IllegalArgumentException invalid) {
                client.execute(() -> {
                    if (pending != load) return;
                    clear();
                    geometryChanged.run();
                });
            }
        });
    }

    private void install(Load load, LoadedPage page, boolean more) {
        for (var piece : page.pieces()) {
            var identity = key(piece, piece.index());
            var existing = pieces.get(identity);
            if (existing != null && !existing.piece().equals(piece))
                throw new IllegalArgumentException("Path preview piece identity changed");

            var previous = pieces.get(key(piece, piece.index() - 1));
            var next = pieces.get(key(piece, piece.index() + 1));
            if (previous != null && !joined(previous.piece(), piece) || next != null && !joined(piece, next.piece()))
                throw new IllegalArgumentException("Discontinuous path preview");

            pieces.put(identity, new ResidentPiece(piece, existing == null ? 1 : existing.leases() + 1));
        }
        var cell = cells.get(load.request.cell());
        if (!page.pieces().isEmpty()) {
            cell.pages.add(page);
            pages++;
        }
        cell.more = more;
        cell.next++;
        pending = null;
    }

    private static boolean joined(Piece first, Piece second) {
        return first.total() == second.total() && first.vertices().getLast().equals(second.vertices().getFirst());
    }

    private static PieceKey key(Piece piece, long index) { return new PieceKey(piece.linkId(), piece.destination(), piece.fromId(), index); }

    void visible(Predicate<AABB> visible, Consumer<Entry> visit) {
        visit(visible, (node, accept) -> node.visible(visible, accept), visit);
    }

    void query(Vec3 from, Vec3 to, double width, Consumer<Entry> visit) {
        var ray = new AABB(from, to).inflate(width);
        visit(ray::intersects, (node, accept) -> node.query(from, to, width, accept), visit);
    }

    private void visit(Predicate<AABB> visible, java.util.function.BiConsumer<Node, Consumer<Entry>> query, Consumer<Entry> visit) {
        var seen = new HashSet<SegmentKey>();
        Consumer<Entry> unique = entry -> {
            if (seen.add(entry.segment().key())) visit.accept(entry);
        };
        for (var entry : cells.entrySet()) {
            if (!visible.test(bounds(entry.getKey()).inflate(16))) continue;
            for (var page : entry.getValue().pages) {
                if (page.geometry() != null) query.accept(page.geometry(), unique);
            }
        }
    }

    private static AABB bounds(Cell cell) {
        double x = cell.x() * (double) Cell.SIZE, y = cell.y() * (double) Cell.SIZE, z = cell.z() * (double) Cell.SIZE;
        return new AABB(x, y, z, x + Cell.SIZE, y + Cell.SIZE, z + Cell.SIZE);
    }

    void clear() {
        worker.getQueue().clear();
        manifest = null;
        verified = false;
        pending = null;
        cells.clear();
        pieces.clear();
        pages = 0;
        anchor = null;
    }

    void stop() {
        clear();
        worker.shutdownNow();
    }
}
