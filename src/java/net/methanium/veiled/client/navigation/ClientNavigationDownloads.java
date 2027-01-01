package net.methanium.veiled.client.navigation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import java.util.zip.DataFormatException;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.navigation.direction.DirectionMap;
import net.methanium.veiled.infrastructure.navigation.direction.DirectionTable;
import net.methanium.veiled.infrastructure.navigation.direction.PieceBytes;
import net.methanium.veiled.infrastructure.navigation.direction.SpotRegion;
import net.methanium.veiled.infrastructure.navigation.direction.WalkField;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceAddress;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceFailurePayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceRequestPayload;
import net.methanium.veiled.network.view.spatial.NavigationReadFailureKind;
import net.methanium.veiled.spatial.navigation.NavigationFragmentLayout;
import net.minecraft.world.phys.Vec3;

/**
 * Fetches one map's navigation data from the cache or the server. Walkable spots come first, then the maps this player
 * will need. Whatever guidance asks for overtakes both. Used on the client thread; files are read on the worker.
 */
final class ClientNavigationDownloads {
    /** Background requests at a time, few enough to leave the connection to the game. */
    static final int BACKGROUND_REQUESTS = 2;
    static final int ATTEMPTS = 3;
    static final int TIMEOUT_TICKS = 400;
    private static final int RETRY_TICKS = 20, BUSY_TICKS = 10, UNAVAILABLE_TICKS = 600;
    private static final int READS = 4;

    private enum State { WAITING, READING, MISSING, REQUESTED, CHECKING, READY }

    private static final class Download {
        final int piece;
        final String hash;
        final int rawBytes;
        State state = State.WAITING;
        byte[] received;
        int fragments, attempt, failures, dueAt;
        WorldIoExecutor.CancellableSubmission<Runnable> work;

        Download(int piece, String hash, int rawBytes) {
            this.piece = piece;
            this.hash = hash;
            this.rawBytes = rawBytes;
        }
    }

    private final NavigationManifestPayload manifest;
    private final ClientNavigationCache cache;
    private final WorldIoExecutor worker;
    private final Consumer<NavigationPieceAddress> request;
    private final ConcurrentLinkedQueue<Runnable> completions = new ConcurrentLinkedQueue<>();
    private final Download tableDownload;
    private final WalkField field = new WalkField();
    private final Map<Integer, DirectionMap> maps = new HashMap<>();
    private final Set<Download> requested = new LinkedHashSet<>();
    private DirectionTable table;
    private List<Download> pieces = List.of();
    private List<Download> urgent = List.of(), background;
    private int demanded = DirectionTable.CORE;
    private long demandRegion;
    private int reading;
    private int ticks;
    private long revision;
    private boolean retired;

    ClientNavigationDownloads(NavigationManifestPayload manifest, ClientNavigationCache cache, WorldIoExecutor worker,
            Consumer<NavigationPieceAddress> request) {
        this.manifest = manifest;
        this.cache = cache;
        this.worker = worker;
        this.request = request;
        tableDownload = new Download(NavigationPieceAddress.TABLE, manifest.hash(), manifest.length());
        urgent = List.of(tableDownload);
    }

    NavigationManifestPayload manifest() { return manifest; }
    /** The direction table, or null until it has arrived. */
    DirectionTable table() { return table; }
    WalkField field() { return field; }
    DirectionMap directions(int map) { return maps.computeIfAbsent(map, ignored -> new DirectionMap()); }
    /** Changes with every piece that arrives. */
    long revision() { return revision; }

    /** Moves everything one destination needs to the front, closest regions first. */
    void demand(int map, Vec3 position) {
        long region = WalkField.regionAt(position.x, position.z);
        if (table == null || demanded == map && (demandRegion == region || urgent.isEmpty())) return;
        demanded = map;
        demandRegion = region;
        urgent = sorted(position, List.of(DirectionTable.CORE, map));
    }

    /** Guidance ended, so the rest continues in the background. */
    void release() {
        if (table == null || demanded == DirectionTable.CORE) return;
        demanded = DirectionTable.CORE;
        urgent = List.of();
    }

    boolean complete() { return table != null && urgent.stream().allMatch(download -> download.state == State.READY); }
    /** Whether something guidance needs has failed repeatedly. It is still retried from time to time. */
    boolean failing() { return urgent.stream().anyMatch(download -> download.state != State.READY && download.failures >= ATTEMPTS); }

    private List<Download> sorted(Vec3 position, List<Integer> wanted) {
        var groups = new LinkedHashMap<Integer, List<Download>>();
        for (int map : wanted) groups.computeIfAbsent(map, ignored -> new ArrayList<>());
        for (var download : pieces) {
            var group = groups.get(table.pieces().get(download.piece).map());
            if (group != null) group.add(download);
        }
        long here = WalkField.regionAt(position.x, position.z);
        var closest = Comparator.comparingInt((Download download) -> distance(table.pieces().get(download.piece).region(), here));
        for (var group : groups.values()) group.sort(closest);
        return groups.values().stream().flatMap(List::stream).toList();
    }

    private static int distance(long region, long other) {
        return Math.max(Math.abs((int) (region >> 32) - (int) (other >> 32)), Math.abs((int) region - (int) other));
    }

    void tick(Vec3 position) {
        ticks++;
        for (Runnable completion; (completion = completions.poll()) != null; ) completion.run();
        if (retired) return;
        if (table != null && background == null) {
            var order = new ArrayList<Integer>();
            order.add(DirectionTable.CORE);
            for (int map : manifest.preloads()) if (map < table.destinations().size()) order.add(map);
            background = sorted(position, order);
        }

        for (var iterator = requested.iterator(); iterator.hasNext(); ) {
            var download = iterator.next();
            if (ticks < download.dueAt) continue;
            iterator.remove();
            failed(download, NavigationReadFailureKind.FAILED);
        }
        fetch(urgent, NavigationPieceRequestPayload.MAX_IN_FLIGHT);
        if (demanded != DirectionTable.CORE && complete()) urgent = List.of();
        if (background != null) {
            fetch(background, BACKGROUND_REQUESTS);
            if (background.stream().allMatch(download -> download.state == State.READY)) background = List.of();
        }
    }

    private void fetch(List<Download> wanted, int limit) {
        int active = requested.size();
        for (var download : wanted) {
            if (download.state == State.WAITING && reading < READS) read(download);
            else if (download.state == State.MISSING && active < limit && ticks >= download.dueAt) {
                send(download);
                active++;
            }
        }
    }

    private void read(Download download) {
        if (submit(download, () -> cache.load(download.hash, download.rawBytes), State.MISSING)) download.state = State.READING;
    }

    private void send(Download download) {
        download.state = State.REQUESTED;
        requested.add(download);
        download.received = null;
        download.fragments = 0;
        download.attempt++;
        download.dueAt = ticks + TIMEOUT_TICKS;
        try {
            request.accept(address(download));
        } catch (RuntimeException failure) {
            Veiled.LOGGER.debug("Navigation request failed", failure);
            requested.remove(download);
            failed(download, NavigationReadFailureKind.FAILED);
        }
    }

    private NavigationPieceAddress address(Download download) {
        return new NavigationPieceAddress(manifest.context(), manifest.sequence(), manifest.hash(), download.piece, download.attempt);
    }

    /** The download an answer belongs to, or null if it has been given up on. */
    private Download awaiting(NavigationPieceAddress address) {
        var download = address.piece() == NavigationPieceAddress.TABLE ? tableDownload
            : address.piece() < pieces.size() ? pieces.get(address.piece()) : null;
        return download != null && download.state == State.REQUESTED && address.equals(address(download)) ? download : null;
    }

    void fragment(NavigationPieceFragmentPayload payload) {
        var download = awaiting(payload.address());
        if (download == null || payload.index() != download.fragments
                || download.piece != NavigationPieceAddress.TABLE && payload.length() != table.pieces().get(download.piece).storedBytes()
                || download.piece == NavigationPieceAddress.TABLE && payload.length() != manifest.length()) return;
        if (download.received == null) download.received = new byte[payload.length()];
        System.arraycopy(payload.bytes(), 0, download.received, payload.index() * NavigationPieceFragmentPayload.FRAGMENT_BYTES, payload.bytes().length);
        download.dueAt = ticks + TIMEOUT_TICKS;
        if (++download.fragments == NavigationFragmentLayout.count(payload.length(), NavigationPieceFragmentPayload.FRAGMENT_BYTES)) check(download);
    }

    void failed(NavigationPieceFailurePayload payload) {
        var download = awaiting(payload.address());
        if (download == null) return;
        requested.remove(download);
        failed(download, payload.kind());
    }

    private void failed(Download download, NavigationReadFailureKind kind) {
        download.state = State.MISSING;
        download.received = null;
        if (kind == NavigationReadFailureKind.BUSY) {
            download.dueAt = ticks + BUSY_TICKS;
            return;
        }
        download.failures++;
        download.dueAt = ticks + (download.failures < ATTEMPTS ? RETRY_TICKS * download.failures : UNAVAILABLE_TICKS);
        if (download.failures == ATTEMPTS) Veiled.LOGGER.warn("Navigation piece {} is unavailable. Trying again later", download.piece);
    }

    private void check(Download download) {
        requested.remove(download);
        var bytes = download.received;
        boolean isTable = download.piece == NavigationPieceAddress.TABLE;
        boolean submitted = submit(download, () -> {
            var raw = isTable ? bytes : PieceBytes.expand(bytes, download.rawBytes);
            if (!PieceBytes.hash(raw).equals(download.hash)) throw new DataFormatException("Downloaded piece differs from its hash");
            cache.store(download.hash, isTable ? PieceBytes.compress(raw) : bytes);
            return raw;
        }, State.MISSING);
        if (submitted) download.state = State.CHECKING;
        else failed(download, NavigationReadFailureKind.BUSY);
        download.received = null;
    }

    private boolean submit(Download download, java.util.concurrent.Callable<byte[]> source, State absent) {
        var work = worker.submitCancellable(() -> {
            var raw = source.call();
            return raw == null ? null : install(download, raw);
        }, () -> {}, ignored -> {});
        if (!work.admitted()) return false;
        download.work = work;
        reading++;
        work.completion().whenComplete((install, failure) -> completions.add(() -> {
            reading--;
            download.work = null;
            if (retired) return;
            if (failure != null) {
                Veiled.LOGGER.debug("Navigation piece {} is damaged", download.piece, failure);
                failed(download, NavigationReadFailureKind.FAILED);
            } else if (install == null) download.state = absent;
            else {
                download.state = State.READY;
                download.failures = 0;
                install.run();
                revision++;
            }
        }));
        return true;
    }

    /** Decodes on the worker and returns what remains to do on the client thread. */
    private Runnable install(Download download, byte[] raw) throws DataFormatException {
        if (download.piece == NavigationPieceAddress.TABLE) {
            var decoded = DirectionTable.decode(raw);
            return () -> {
                table = decoded;
                pieces = java.util.stream.IntStream.range(0, decoded.pieces().size())
                    .mapToObj(index -> new Download(index, decoded.pieces().get(index).hash(), decoded.pieces().get(index).rawBytes())).toList();
                urgent = List.of();
            };
        }
        var piece = table.pieces().get(download.piece);
        if (piece.map() != DirectionTable.CORE) return () -> directions(piece.map()).put(piece.region(), raw);
        var spots = SpotRegion.decode(raw);
        return () -> field.put(piece.region(), spots);
    }

    void retire() {
        retired = true;
        if (tableDownload.work != null) tableDownload.work.cancel();
        for (var piece : pieces) if (piece.work != null) piece.work.cancel();
        completions.clear();
    }
}
