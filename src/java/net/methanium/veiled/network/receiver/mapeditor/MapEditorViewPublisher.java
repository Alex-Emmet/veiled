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
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.network.payload.cartography.PathSourceProtocol;
import net.methanium.veiled.network.payload.cartography.PathPreviewProtocol;
import net.methanium.veiled.server.runtime.VeiledPermissions;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.authoring.MapEditorListener;
import net.methanium.veiled.map.authoring.MapEditorStatus;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.network.payload.cartography.MapEditorClosedPayload;
import net.methanium.veiled.network.payload.cartography.MapEditorPathPreviewPayload;
import net.methanium.veiled.network.payload.cartography.MapEditorViewPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class MapEditorViewPublisher implements MapEditorListener {
    private record Report(UUID id, net.methanium.veiled.network.view.cartography.MapEditorView view,
            PathNetworkDefinition paths, long baseRevision, PathNetworkDefinition basePaths, EditorRuntimeRegistry runtimes) {}
    private static final java.util.Map<ServerPlayer, Report> reports = new java.util.WeakHashMap<>();
    private static final java.util.Map<ServerPlayer, PathSourceDelivery> pathTransfers = new java.util.WeakHashMap<>();
    private static final java.util.Map<ServerPlayer, Integer> lastPathPageTick = new java.util.WeakHashMap<>();

    static void requestPathSource(ServerPlayer player, PathSourceProtocol.Request request) {
        var report = reports.get(player);
        if (report == null || !request.session().equals(report.view().sessionId())
                || request.revision() != report.view().pathSource().revision() || report.view().pathSource().empty()) return;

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
    static void requestPage(ServerPlayer player, net.methanium.veiled.network.payload.cartography.MapEditorIssuePageRequest request) {
        var report = reports.get(player);
        if (report == null || !report.id().equals(request.reportId())
                || !report.view().sessionId().equals(request.sessionId()) || request.offset() < 0
                || request.offset() % 256 != 0 || request.offset() > report.view().issues().size()) return;
        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.cartography.MapEditorIssuePagePayload(
            report.view().issuePage(report.id(), request.offset(), request.query(), request.severity(), request.category(), request.translatedCodes()),
            request.query(), request.severity(), request.category(), request.translatedCodes()));
    }
    private final MinecraftServer server;
    private final EditorRuntimeRegistry runtimes;
    private record PreviewSend(ServerPlayer player, PathPreviewProtocol.Request request) {}
    private final java.util.Map<UUID, UUID> previews = new java.util.HashMap<>();
    private static final java.util.Map<ServerPlayer, PathPreviewProtocol.Request> previewRequests = new java.util.WeakHashMap<>();

    static void requestPathPreview(ServerPlayer player, PathPreviewProtocol.Request request) {
        if (previewRequests.containsKey(player) || !VeiledPermissions.canAdminister(player.createCommandSourceStack())) return;
        var server = player.level().getServer();
        var manager = net.methanium.veiled.server.ServerRuntime.get(server);
        var workspace = manager.mapAdmin().workspaceFor(player.getUUID());
        if (workspace == null || player.level() != workspace.runtime().level()) return;

        var report = reports.get(player);
        if (report == null || !report.view().sessionId().equals(request.session())
                || report.view().draftRevision() != workspace.document().draftRevision()
                || report.view().pathSource().revision() != workspace.document().pathSourceRevision()) return;

        long world = report.runtimes().worldRevision(workspace.runtime());
        var preview = workspace.pathPreview(world);
        if (preview == null || !preview.manifest().id().equals(request.preview())
                || !ServerPlayNetworking.canSend(player, PathPreviewProtocol.Page.TYPE)) return;

        var current = net.methanium.veiled.map.navigation.CompiledPathPreview.Cell.containing(player.position());
        var cell = request.cell();
        if (Math.abs((long) cell.x() - current.x()) > 2 || Math.abs((long) cell.y() - current.y()) > 2
                || Math.abs((long) cell.z() - current.z()) > 2) return;

        previewRequests.put(player, request);
        workspace.readPathPreview(preview, cell, request.sequence()).whenCompleteAsync((page, failure) -> {
            if (previewRequests.get(player) != request) return;
            if (failure != null) {
                previewRequests.remove(player, request);
                return;
            }
            var scheduler = manager.assetSendScheduler();
            if (!scheduler.offer(new PreviewSend(player, request), player, () -> PathPreviewProtocol.PAGE_BYTES, () -> {
                var activeReport = reports.get(player);
                if (previewRequests.get(player) == request && activeReport != null
                        && activeReport.view().sessionId().equals(request.session())
                        && player.level() == workspace.runtime().level()
                        && VeiledPermissions.canAdminister(player.createCommandSourceStack())
                        && workspace.pathPreview(report.runtimes().worldRevision(workspace.runtime())) == preview) {
                    ServerPlayNetworking.send(player, new PathPreviewProtocol.Page(request, page));
                }
                return false;
            }, () -> () -> previewRequests.remove(player, request))) previewRequests.remove(player, request);
        }, server);
    }
    private final java.util.Map<UUID, MapEditorStatus> previous = new java.util.HashMap<>();

    public MapEditorViewPublisher(MinecraftServer server, EditorRuntimeRegistry runtimes) {
        this.server = server;
        this.runtimes = runtimes;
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
        previous.remove(administrator);
        previews.remove(administrator);
        previewRequests.keySet().removeIf(player -> player.getUUID().equals(administrator));
        reports.keySet().removeIf(player -> player.getUUID().equals(administrator));
        pathTransfers.keySet().removeIf(player -> player.getUUID().equals(administrator));
        lastPathPageTick.keySet().removeIf(player -> player.getUUID().equals(administrator));
        ServerPlayer player = server.getPlayerList().getPlayer(administrator);
        if (player != null) ServerPlayNetworking.send(player, new MapEditorClosedPayload(sessionId));
    }

    private void publish(UUID administrator, MapEditorStatus status) {
        ServerPlayer player = server.getPlayerList().getPlayer(administrator);
        RuntimeMap runtime = runtimes.get(administrator);
        if (player == null || runtime == null) return;
        String levelId = runtime.level().dimension().identifier().toString();
        var published = net.methanium.veiled.server.ServerRuntime.get(server).maps().get(status.definition().id());
        var view = MapEditorViewProjector.project(status, levelId, published == null
            || !java.util.Objects.equals(published.cartography(), status.definition().cartography()));
        var old = previous.put(administrator, status);
        if (old != null && old.sessionId().equals(status.sessionId()) && old.cartographyRevision() != status.cartographyRevision()
                && old.definition().cartography() != null && status.definition().cartography() != null) {
            var delta = net.methanium.veiled.map.cartography.model.CartographyDelta.between(old.definition().cartography(), status.definition().cartography());
            byte[] bytes = CartographyDeltaCodec.encode(delta);
            if (bytes != null)
                ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.cartography.CartographyEditorDeltaPayload(
                    status.sessionId(), old.cartographyRevision(), status.cartographyRevision(), bytes));
        }
        var reportId = UUID.randomUUID();
        var prior = reports.get(player);
        long baseRevision = -1;
        PathNetworkDefinition basePaths = null;
        if (prior != null && view.sessionId().equals(prior.view().sessionId())) {
            if (view.pathSource().revision() == prior.view().pathSource().revision()) {
                baseRevision = prior.baseRevision();
                basePaths = prior.basePaths();
            } else {
                baseRevision = prior.view().pathSource().revision();
                basePaths = prior.paths();
                pathTransfers.remove(player);
            }
        }
        reports.put(player, new Report(reportId, view, status.definition().paths(), baseRevision, basePaths, runtimes));
        ServerPlayNetworking.send(player, new MapEditorViewPayload(view.issuePage(reportId, 0)));

        long world = view.evidence().current().worldRevision();
        var workspace = net.methanium.veiled.server.ServerRuntime.get(server).mapAdmin().workspaceFor(administrator);
        var preview = workspace == null ? null : workspace.pathPreview(world);
        if (preview == null) {
            previews.remove(administrator);
        } else if (!preview.manifest().id().equals(previews.get(administrator))
                && ServerPlayNetworking.canSend(player, MapEditorPathPreviewPayload.TYPE)) {
            ServerPlayNetworking.send(player, new MapEditorPathPreviewPayload(view.sessionId(), view.draftRevision(), world,
                view.pathSource().revision(), preview.manifest()));
            previews.put(administrator, preview.manifest().id());
        }
    }
}
