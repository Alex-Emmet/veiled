package net.methanium.veiled.network.receiver.mapeditor;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import java.util.UUID;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.world.api.EditorInspectionWorlds;
import net.methanium.veiled.map.navigation.CompiledPathPreview;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.persistence.PathSourceRepository.Cell;
import net.methanium.veiled.map.persistence.PathSourceRepository.HeadConflict;
import net.methanium.veiled.network.payload.cartography.PathSourceProtocol;
import net.methanium.veiled.network.payload.cartography.AuthoredPathWindowProtocol;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol;
import net.methanium.veiled.network.payload.cartography.PathPreviewProtocol;
import net.methanium.veiled.server.runtime.VeiledPermissions;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.authoring.MapEditorListener;
import net.methanium.veiled.map.authoring.MapEditorStatus;
import net.methanium.veiled.map.authoring.MapEditorWorkspace;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.network.payload.cartography.MapEditorClosedPayload;
import net.methanium.veiled.network.payload.cartography.MapEditorPathPreviewPayload;
import net.methanium.veiled.network.payload.cartography.MapEditorViewPayload;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class MapEditorViewPublisher implements MapEditorListener {
    private record Report(UUID id, net.methanium.veiled.network.view.cartography.MapEditorView view,
            PathNetworkDefinition paths, long baseRevision, PathNetworkDefinition basePaths, EditorRuntimeRegistry runtimes,
            EditorInspectionWorlds worker, net.methanium.veiled.network.view.cartography.MapEditorIssueIndex issues) {}
    private static final java.util.Map<ServerPlayer, Report> reports = new java.util.WeakHashMap<>();
    private static final java.util.Map<ServerPlayer, PathSourceDelivery> pathTransfers = new java.util.WeakHashMap<>();
    private static final java.util.Map<ServerPlayer, Integer> lastPathPageTick = new java.util.WeakHashMap<>();
    private static final java.util.Map<ServerPlayer, PathSourceWindowProtocol.Window> windowRequests = new java.util.WeakHashMap<>();

    static void requestPathSource(ServerPlayer player, PathSourceProtocol.Request request) {
        var report = reports.get(player);
        if (report == null || !request.session().equals(report.view().sessionId())
                || request.revision() != report.view().pathSource().revision() || report.paths() == null
                || report.view().pathSource().empty()) return;

        int tick = player.level().getServer().getTickCount();
        if (java.util.Objects.equals(lastPathPageTick.put(player, tick), tick)) return;
        var transfer = pathTransfers.get(player);
        if (request.sequence() == 0 && (transfer == null || !transfer.matches(request))) {
            var base = request.base() >= 0 && request.base() == report.baseRevision() ? report.basePaths() : null;
            transfer = new PathSourceDelivery(request, report.paths(), base);
            pathTransfers.put(player, transfer);
        }
        if (transfer == null || !transfer.matches(request)) return;
        var page = transfer.page(request.sequence());
        if (page != null) ServerPlayNetworking.send(player, page);
    }

    static void requestPathWindow(ServerPlayer player, PathSourceWindowProtocol.Request request) {
        requestPathWindow(player, request, PathSourceWindowProtocol.Page.TYPE, view -> PathSourceWindow.read(view, request),
            status -> PathSourceWindowProtocol.Page.failed(request, status));
    }

    static void requestPathWindow(ServerPlayer player, AuthoredPathWindowProtocol.Request request) {
        requestPathWindow(player, request, AuthoredPathWindowProtocol.Page.TYPE, view -> PathSourceWindow.read(view, request),
            status -> AuthoredPathWindowProtocol.Page.failed(request, status));
    }

    @FunctionalInterface
    private interface WindowRead<P> {
        P read(net.methanium.veiled.map.persistence.PathSourceRepository.View source) throws java.io.IOException;
    }

    private static <P extends net.minecraft.network.protocol.common.custom.CustomPacketPayload> void requestPathWindow(
            ServerPlayer player, PathSourceWindowProtocol.Window request,
            net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type<P> responseType, WindowRead<P> read,
            java.util.function.Function<PathSourceWindowProtocol.Status, P> failed) {
        if (windowRequests.containsKey(player) || !VeiledPermissions.canAdminister(player.createCommandSourceStack())
                || !ServerPlayNetworking.canSend(player, responseType)) return;
        var report = reports.get(player);
        if (!matchesWindow(report, request)) return;

        var editor = activeEditor(player);
        if (editor == null) return;
        if (request.cell() != null) {
            var position = player.position();
            var center = Cell.containing(position.x(), position.y(), position.z());
            var cell = request.cell();
            if (cell.x() < center.x() - 3 || cell.x() > center.x() + 3 || cell.y() < center.y() - 3
                    || cell.y() > center.y() + 3 || cell.z() < center.z() - 3 || cell.z() > center.z() + 3) return;
        }

        var maps = editor.manager().maps();
        var workspace = editor.workspace();
        var revision = maps.pathSourceHead(workspace.mapId()).orElse(null);
        if (revision == null || revision.ordinal() != request.revision()) {
            ServerPlayNetworking.send(player, failed.apply(PathSourceWindowProtocol.Status.STALE));
            return;
        }

        windowRequests.put(player, request);
        report.worker().submitArtifact(PerformanceStage.NAVIGATION_ARTIFACT_READ, () -> {
            try (var current = maps.currentPathSource(revision)) {
                return read.read(current);
            } catch (HeadConflict conflict) {
                return failed.apply(PathSourceWindowProtocol.Status.STALE);
            }
        }).whenCompleteAsync((page, failure) -> {
            if (!windowRequests.remove(player, request) || workspace.runtime() == null || player.level() != workspace.runtime().level()
                    || !VeiledPermissions.canAdminister(player.createCommandSourceStack())
                    || !matchesWindow(reports.get(player), request)) return;

            var result = page;
            if (maps.pathSourceHead(workspace.mapId()).filter(revision::equals).isEmpty()) {
                result = failed.apply(PathSourceWindowProtocol.Status.STALE);
            } else if (failure != null) {
                result = failed.apply(PathSourceWindowProtocol.Status.UNAVAILABLE);
            }
            ServerPlayNetworking.send(player, result);
        }, editor.server());
    }

    private static boolean matchesWindow(Report report, PathSourceWindowProtocol.Window request) {
        return report != null && report.view().sessionId().equals(request.session())
            && report.view().pathSource().repositoryRevision() == request.revision();
    }

    private record ActiveEditor(MinecraftServer server, GameManager manager, MapEditorWorkspace workspace) {}

    private static ActiveEditor activeEditor(ServerPlayer player) {
        var server = player.level().getServer();
        var manager = ServerRuntime.get(server);
        var workspace = manager.mapAdmin().workspaceFor(player.getUUID());
        return workspace == null || workspace.runtime() == null || player.level() != workspace.runtime().level()
            ? null : new ActiveEditor(server, manager, workspace);
    }
    static void requestPage(ServerPlayer player, net.methanium.veiled.network.payload.cartography.MapEditorIssuePageRequest request) {
        var report = reports.get(player);
        if (report == null || !report.id().equals(request.reportId())
                || !report.view().sessionId().equals(request.sessionId()) || request.offset() < 0
                || request.offset() % 256 != 0 || request.offset() > report.view().issues().size()) return;
        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.cartography.MapEditorIssuePagePayload(
            report.issues().page(request.offset(), request.query(), request.severity(), request.category(), request.translatedCodes()),
            request.query(), request.severity(), request.category(), request.translatedCodes()));
    }
    private final MinecraftServer server;
    private final EditorRuntimeRegistry runtimes;
    private final EditorInspectionWorlds worker;
    private record PreviewSend(ServerPlayer player, PathPreviewProtocol.Request request) {}
    private record PreviewDelivery(UUID id, long worldRevision) {}
    private final java.util.Map<UUID, PreviewDelivery> previews = new java.util.HashMap<>();
    private static final java.util.Map<ServerPlayer, PathPreviewProtocol.Request> previewRequests = new java.util.WeakHashMap<>();

    static void requestPathPreview(ServerPlayer player, PathPreviewProtocol.Request request) {
        if (previewRequests.containsKey(player) || !VeiledPermissions.canAdminister(player.createCommandSourceStack())) return;
        var editor = activeEditor(player);
        if (editor == null) return;

        var workspace = editor.workspace();
        var manager = editor.manager();
        var report = reports.get(player);
        if (report == null || !report.view().sessionId().equals(request.session())
                || report.view().draftRevision() != workspace.document().draftRevision()
                || report.view().pathSource().revision() != workspace.document().pathSourceRevision()) return;

        long geometry = report.runtimes().geometryRevision(workspace.runtime());
        long repositoryRevision = manager.maps().pathSourceHead(workspace.mapId()).map(value -> value.ordinal()).orElse(-1L);
        if (repositoryRevision != report.view().pathSource().repositoryRevision()) return;

        var preview = workspace.pathPreview(geometry, repositoryRevision);
        if (preview == null || !preview.manifest().id().equals(request.preview())
                || !ServerPlayNetworking.canSend(player, PathPreviewProtocol.Page.TYPE)) return;

        var cell = request.cell();
        if (!inPreviewRange(player, cell)) return;

        previewRequests.put(player, request);
        workspace.readPathPreview(preview, cell, request.sequence()).whenCompleteAsync((page, failure) -> {
            if (previewRequests.get(player) != request) return;
            if (failure != null) {
                previewRequests.remove(player, request);
                return;
            }
            var scheduler = manager.assetSendScheduler();
            if (!scheduler.offer(new PreviewSend(player, request), player, () -> PathPreviewProtocol.PAGE_BYTES + 128, sender -> {
                var activeReport = reports.get(player);
                if (previewRequests.get(player) == request && activeReport != null
                        && activeReport.view().sessionId().equals(request.session())
                        && activeReport.view().pathSource().repositoryRevision() == repositoryRevision
                        && workspace.runtime() != null && player.level() == workspace.runtime().level()
                        && inPreviewRange(player, cell) && VeiledPermissions.canAdminister(player.createCommandSourceStack())
                        && workspace.pathPreview(report.runtimes().geometryRevision(workspace.runtime()),
                            manager.maps().pathSourceHead(workspace.mapId()).map(value -> value.ordinal()).orElse(-1L)) == preview) {
                    sender.send(new PathPreviewProtocol.Page(request, page));
                }
                return false;
            }, () -> () -> previewRequests.remove(player, request))) previewRequests.remove(player, request);
        }, editor.server());
    }
    private static boolean inPreviewRange(ServerPlayer player, CompiledPathPreview.Cell cell) {
        var current = CompiledPathPreview.Cell.containing(player.position());
        return Math.abs((long) cell.x() - current.x()) <= 2 && Math.abs((long) cell.y() - current.y()) <= 2
            && Math.abs((long) cell.z() - current.z()) <= 2;
    }


    public MapEditorViewPublisher(MinecraftServer server, EditorRuntimeRegistry runtimes, EditorInspectionWorlds worker) {
        this.server = server;
        this.runtimes = runtimes;
        this.worker = worker;
    }

    @Override
    public void opened(UUID administrator, MapEditorStatus status) {
        publish(administrator, status);
    }

    @Override
    public void changed(UUID administrator, MapEditorStatus status) {
        publish(administrator, status);
    }

    @Override
    public void progress(UUID administrator, UUID sessionId, net.methanium.veiled.map.authoring.progress.EditorSaveProgress progress) {
        var player = server.getPlayerList().getPlayer(administrator);
        if (player != null) ServerPlayNetworking.send(player,
            new net.methanium.veiled.network.payload.cartography.MapEditorSaveProgressPayload(sessionId, progress));
    }

    @Override
    public void closed(UUID administrator, UUID sessionId) {
        previews.remove(administrator);
        previewRequests.keySet().removeIf(player -> player.getUUID().equals(administrator));
        reports.keySet().removeIf(player -> player.getUUID().equals(administrator));
        pathTransfers.keySet().removeIf(player -> player.getUUID().equals(administrator));
        windowRequests.keySet().removeIf(player -> player.getUUID().equals(administrator));
        lastPathPageTick.keySet().removeIf(player -> player.getUUID().equals(administrator));
        ServerPlayer player = server.getPlayerList().getPlayer(administrator);
        if (player != null) ServerPlayNetworking.send(player, new MapEditorClosedPayload(sessionId));
    }

    private void publish(UUID administrator, MapEditorStatus status) {
        ServerPlayer player = server.getPlayerList().getPlayer(administrator);
        RuntimeMap runtime = runtimes.get(administrator);
        if (player == null || runtime == null) return;
        String levelId = runtime.level().dimension().identifier().toString();
        var maps = net.methanium.veiled.server.ServerRuntime.get(server).maps();
        var published = maps.get(status.definition().id());
        var paths = status.nativeSource() == null ? status.definition().paths() : null;
        var view = MapEditorViewProjector.project(status, levelId, published == null
            || !java.util.Objects.equals(published.cartography(), status.definition().cartography()));
        var pathRef = view.pathSource();
        var reportId = UUID.randomUUID();
        var prior = reports.get(player);
        long baseRevision = -1;
        PathNetworkDefinition basePaths = null;
        if (paths != null && prior != null && prior.paths() != null && view.sessionId().equals(prior.view().sessionId())) {
            if (view.pathSource().revision() == prior.view().pathSource().revision()) {
                baseRevision = prior.baseRevision();
                basePaths = prior.basePaths();
            } else {
                baseRevision = prior.view().pathSource().revision();
                basePaths = prior.paths();
                pathTransfers.remove(player);
            }
        }
        var issues = new net.methanium.veiled.network.view.cartography.MapEditorIssueIndex(view, reportId);
        reports.put(player, new Report(reportId, view, paths, baseRevision, basePaths, runtimes, worker, issues));
        ServerPlayNetworking.send(player, new MapEditorViewPayload(issues.page(0, "", "", "", java.util.List.of())));

        long world = view.evidence().current().worldRevision();
        var workspace = net.methanium.veiled.server.ServerRuntime.get(server).mapAdmin().workspaceFor(administrator);
        var preview = workspace == null ? null : workspace.pathPreview(runtimes.geometryRevision(workspace.runtime()), pathRef.repositoryRevision());
        if (preview == null) {
            previews.remove(administrator);
        } else {
            var delivery = new PreviewDelivery(preview.manifest().id(), world);
            if (!delivery.equals(previews.get(administrator))
                    && ServerPlayNetworking.canSend(player, MapEditorPathPreviewPayload.TYPE)) {
                ServerPlayNetworking.send(player, new MapEditorPathPreviewPayload(view.sessionId(), view.draftRevision(), world,
                    view.pathSource().revision(), pathRef.repositoryRevision(), preview.manifest()));
                previews.put(administrator, delivery);
            }
        }
    }
}
