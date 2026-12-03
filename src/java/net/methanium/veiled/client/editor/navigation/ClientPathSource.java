package net.methanium.veiled.client.editor.navigation;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.navigation.PathEditorGeometry.DestinationStatus;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.persistence.PathSourceRepository.Destination;
import net.methanium.veiled.network.payload.cartography.AuthoredPathWindowProtocol;
import net.methanium.veiled.network.payload.cartography.PathSourceProtocol;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.methanium.veiled.network.view.cartography.PathSourceRef;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

public final class ClientPathSource {
    private static final long RETRY_NANOS = TimeUnit.SECONDS.toNanos(4);
    private static final PathEditorGeometry EMPTY_GEOMETRY = new PathEditorGeometry(PathNetworkDefinition.EMPTY);
    private static final ThreadPoolExecutor worker = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1), Thread.ofPlatform().daemon().name("Veiled-path-source").factory(),
        new ThreadPoolExecutor.DiscardOldestPolicy());

    private record Identity(UUID session, PathSourceRef source) {}
    private record Installed(Identity identity, PathNetworkDefinition paths) {}

    private static final class Transfer {
        final UUID id = UUID.randomUUID();
        final Installed base;
        final boolean recovery;
        int sequence;
        int attempts;
        long nextRequest;
        boolean decoding;
        PathSourceAssembly assembly;
        long effectiveBase = Long.MIN_VALUE;

        Transfer(Installed base, boolean recovery) {
            this.base = base;
            this.recovery = recovery;
        }
        long baseRevision() { return base == null ? -1 : base.identity().source().revision(); }
    }

    private static Identity expected;
    private static Installed installed;
    private static Transfer transfer;
    private static ClientPathWindow window;
    private static UUID inspectedDestination;
    private static UUID inspectedPoint;
    private static boolean failed;

    private ClientPathSource() {}

    private static Identity identity(MapEditorView view) {
        return view == null ? null : new Identity(view.sessionId(), view.pathSource());
    }

    public static PathNetworkDefinition source(MapEditorView view) {
        return installed != null && installed.identity().equals(identity(view)) ? installed.paths() : null;
    }

    public static String statusKey() {
        return "hud.veiled.map_editor.paths." + (failed ? "source_unavailable" : "loading_source");
    }

    public static void install(MapEditorView view) {
        var next = identity(view);
        if (Objects.equals(expected, next)) return;
        UUID priorSession = expected == null ? null : expected.session();
        var previousWindow = window;
        expected = next;
        transfer = null;
        window = null;
        failed = false;
        worker.getQueue().clear();
        if (next == null || !next.session().equals(priorSession)) {
            installed = null;
            inspectedDestination = null;
            inspectedPoint = null;
        }
        if (next == null) return;
        if (next.source().windowed()) {
            installed = null;
            window = new ClientPathWindow(next.session(), next.source().repositoryRevision(), previousWindow);
        } else if (next.source().empty()) publish(next, PathNetworkDefinition.EMPTY, EMPTY_GEOMETRY);
        else {
            var base = installed != null && installed.identity().source().revision() < next.source().revision() ? installed : null;
            transfer = new Transfer(base, false);
        }
    }

    public static void inspectDestination(UUID destination) {
        inspectedDestination = destination;
    }

    public static void inspectPoint(UUID point) {
        inspectedPoint = point;
    }

    static void changePointPage(boolean restart) {
        if (window != null) window.changePointPage(restart);
    }

    static boolean changingPointPage() {
        return window != null && window.changingPointPage() && !window.failed();
    }

    public static boolean hasAnotherApproachPage(UUID id) {
        return window != null && window.hasAnotherApproachPage(id);
    }

    public static void advanceApproachPage(UUID id) {
        if (window != null) window.advanceApproachPage(id);
    }

    public static boolean hasDestination(UUID destination) {
        return window == null || window.hasDestination(destination);
    }

    static DestinationStatus destinationStatus(UUID id) {
        return window == null ? DestinationStatus.AUTOMATIC : window.destinationStatus(id);
    }

    static void tick(Minecraft client, UUID selectedPoint, UUID selectedDestination, List<Destination> destinations) {
        if (window != null) {
            var view = ClientMapEditorState.view();
            if (client.player == null || client.level == null || view == null
                    || !client.level.dimension().identifier().toString().equals(view.levelId())) {
                window.clearAuthored();
                return;
            }
            window.tick(client.player.position(), selectedPoint != null ? selectedPoint : inspectedPoint,
                inspectedDestination != null ? inspectedDestination : selectedDestination, destinations, PathEditorTool.active(client));
            var result = window.takeProjection();
            if (result != null) publish(expected, result, new PathEditorGeometry(result));
            if (window.failed()) {
                installed = null;
                failed = true;
            }
            return;
        }
        if (transfer == null || transfer.decoding || !ClientPlayNetworking.canSend(PathSourceProtocol.Request.TYPE)) return;
        long now = System.nanoTime();
        if (now < transfer.nextRequest) return;
        if (++transfer.attempts > 3) {
            recover(transfer);
            return;
        }

        transfer.nextRequest = now + RETRY_NANOS;
        ClientPlayNetworking.send(new PathSourceProtocol.Request(expected.session(), transfer.id,
            expected.source().revision(), transfer.baseRevision(), transfer.sequence));
    }

    public static void accept(PathSourceWindowProtocol.Page page) {
        if (window != null) window.accept(page);
    }

    public static void accept(AuthoredPathWindowProtocol.Page page) {
        if (window != null) window.accept(page);
    }

    static List<ClientAuthoredPathWindow.Bounds> authoredBounds(Vec3 position) {
        return window == null ? List.of() : window.authoredBounds(position);
    }

    public static void accept(PathSourceProtocol.Page page) {
        if (expected == null || transfer == null || transfer.decoding
                || !expected.session().equals(page.session()) || expected.source().revision() != page.revision()
                || !transfer.id.equals(page.transfer()) || page.sequence() < transfer.sequence) return;
        if (page.sequence() != transfer.sequence || page.base() != -1 && page.base() != transfer.baseRevision()) {
            recover(transfer);
            return;
        }

        var incoming = expected;
        var pending = transfer;
        var client = Minecraft.getInstance();
        pending.decoding = true;
        worker.execute(() -> {
            try {
                if (pending.assembly == null) {
                    pending.effectiveBase = page.base();
                    var base = page.base() == -1 ? null : pending.base.paths();
                    pending.assembly = new PathSourceAssembly(incoming.source(), base);
                }
                if (pending.effectiveBase != page.base()) throw new IllegalArgumentException("Path source base changed");
                var result = pending.assembly.accept(page);
                var geometry = result == null ? null : new PathEditorGeometry(result);
                client.execute(() -> complete(incoming, pending, result, geometry));
            } catch (RuntimeException invalid) {
                client.execute(() -> {
                    if (transfer != pending) return;
                    if (invalid instanceof PathSourceAssembly.BudgetExceeded && pending.base == null) {
                        transfer = null;
                        failed = true;
                    } else recover(pending);
                });
            }
        });
    }

    private static void complete(Identity incoming, Transfer pending, PathNetworkDefinition result, PathEditorGeometry geometry) {
        if (transfer != pending || !incoming.equals(expected)) return;
        if (result != null) {
            transfer = null;
            publish(incoming, result, geometry);
        } else {
            pending.sequence++;
            pending.attempts = 0;
            pending.nextRequest = 0;
            pending.decoding = false;
        }
    }

    private static void recover(Transfer rejected) {
        if (!rejected.recovery) transfer = new Transfer(null, true);
        else {
            transfer = null;
            failed = true;
        }
    }

    private static void publish(Identity incoming, PathNetworkDefinition paths, PathEditorGeometry geometry) {
        installed = new Installed(incoming, paths);
        PathEditorTool.installSource(paths, geometry);
    }

    static void stop() {
        install(null);
        worker.shutdownNow();
    }
}
