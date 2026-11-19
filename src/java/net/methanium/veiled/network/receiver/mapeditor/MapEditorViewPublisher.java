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

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.authoring.MapEditorListener;
import net.methanium.veiled.map.authoring.MapEditorStatus;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.network.payload.cartography.MapEditorClosedPayload;
import net.methanium.veiled.network.payload.cartography.MapEditorViewPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class MapEditorViewPublisher implements MapEditorListener {
    private record Report(UUID id, net.methanium.veiled.network.view.cartography.MapEditorView view) {}
    private static final java.util.Map<ServerPlayer, Report> reports = new java.util.WeakHashMap<>();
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
        reports.keySet().removeIf(player -> player.getUUID().equals(administrator));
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
        reports.put(player, new Report(reportId, view));
        ServerPlayNetworking.send(player, new MapEditorViewPayload(view.issuePage(reportId, 0)));
    }
}
