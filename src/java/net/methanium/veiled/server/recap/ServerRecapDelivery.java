package net.methanium.veiled.server.recap;

import net.methanium.veiled.presentation.recap.FinalMatchProjection;
import net.methanium.veiled.game.session.state.*;

import java.util.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.recap.*;
import net.methanium.veiled.presentation.recap.model.RecapKey;
import net.methanium.veiled.server.audience.MatchAudienceService;
import net.methanium.veiled.server.runtime.AssetSendScheduler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Authorisation and delivery belong to the server adapter, not the result codec. */
public final class ServerRecapDelivery implements AutoCloseable {
    private record TransferKey(UUID player, RecapKey recap) {}
    private final java.util.function.Supplier<UUID> roomEpoch;
    private final java.util.function.Supplier<GameSession> currentSession;
    private final java.util.function.BooleanSupplier terminating;
    private final MatchAudienceService observers;
    private final net.methanium.veiled.server.presentation.MatchPacketSender packets;
    private final MinecraftServer server;
    private final MatchRecapArchive archive;
    private final RecapLegacyTransfers transfers;
    private final RecapPageTransfers pages;
    private record PendingCapture(FinalMatchProjection projection, Set<UUID> audience,
            java.util.concurrent.CompletableFuture<FinalMatchProjection.Result> result) {}
    private final Map<RecapKey, PendingCapture> pendingCaptures = new LinkedHashMap<>();
    private final Map<TransferKey, RecapDeliveryPurpose> purposes = new HashMap<>();
    private final Map<UUID, Long> requestedAt = new HashMap<>();

    private record LiveDelivery(UUID match, UUID admission, String hash, MatchEndPayload.Purpose purpose) {}
    private final Map<ServerPlayer, LiveDelivery> liveDeliveries = new IdentityHashMap<>();
    private final Map<ServerPlayer, Long> liveRequestedAt = new IdentityHashMap<>();

    public ServerRecapDelivery(MinecraftServer server, java.util.function.Supplier<UUID> roomEpoch,
            java.util.function.Supplier<GameSession> session, java.util.function.BooleanSupplier terminating,
            MatchAudienceService observers, AssetSendScheduler assets,
            net.methanium.veiled.server.presentation.MatchPacketSender packets) {
        this.server = server; this.roomEpoch = roomEpoch; this.currentSession = session; this.terminating = terminating;
        this.observers = observers; this.packets = packets;
        var archiveRoot = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("veiled").resolve("recaps");
        var archiveConfig = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("veiled").resolve("recap-archive.properties");
        RecapArchivePolicy policy;
        try {
            policy = RecapArchivePolicy.load(archiveConfig);
        } catch (java.io.IOException | RuntimeException invalid) {
            net.methanium.veiled.Veiled.LOGGER.warn("Could not load recap archive retention policy", invalid);
            policy = RecapArchivePolicy.DEFAULT;
        }
        archive = new MatchRecapArchive(archiveRoot, policy);
        var transferContext = new RecapTransferContext(server, archive, assets, packets);
        transfers = new RecapLegacyTransfers(transferContext);
        pages = new RecapPageTransfers(transferContext);
    }

    public java.util.concurrent.CompletableFuture<FinalMatchProjection.Result> prepare(FinalMatchProjection projection) {
        return archive.project(projection);
    }

    public void capture(GameSession session, boolean shuttingDown) {
        if (session.phase() != MatchPhase.GAME_END) {
            if (!shuttingDown) return;
            session.beginGameEnd();
        }
        if (!session.historySealed()) session.sealRecapHistory();
        var presentation = (net.methanium.veiled.server.match.MinecraftPresentation) session.presentation();
        var projection = presentation.projection();
        if (projection == null || !projection.identity().room().equals(roomEpoch.get())) return;
        var identity = projection.identity();
        var key = new RecapKey(identity.room(), identity.match());
        if (pendingCaptures.containsKey(key) || archive.contains(key)) return;
        Set<UUID> audience = new HashSet<>();
        session.players().forEach(player -> audience.add(player.id()));
        audience.addAll(observers.recapAudience(session.matchId()));
        pendingCaptures.put(key, new PendingCapture(projection, Set.copyOf(audience), presentation.projectionResult()));
        observers.forgetRecapAudience(session.matchId());
    }

    private void finishCaptures() {
        var iterator = pendingCaptures.entrySet().iterator();
        while (iterator.hasNext()) {
            var capture = iterator.next();
            var pending = capture.getValue();
            if (!pending.result().isDone()) continue;
            try {
                var result = pending.result().join();
                iterator.remove();
                if (!pending.projection().identity().equals(result.identity())) continue;
                archive.capture(capture.getKey(), result.recap(), pending.audience(),
                    result.identity(), result.recapFailure() != null);
            } catch (java.util.concurrent.CompletionException failure) {
                if (failure.getCause() instanceof java.util.concurrent.RejectedExecutionException) {
                    capture.setValue(new PendingCapture(pending.projection(), pending.audience(), prepare(pending.projection())));
                    continue;
                }
                iterator.remove();
                net.methanium.veiled.Veiled.LOGGER.error("Could not prepare archived match {}", capture.getKey(), failure.getCause());
            }
        }
    }

    public void tick() {
        var active = currentSession.get();
        if (active == null || active.phase() != MatchPhase.GAME_END) { liveDeliveries.clear(); liveRequestedAt.clear(); }
        if (active != null && active.phase() == MatchPhase.GAME_END && active.matchEnd().plan() != null
                && !terminating.getAsBoolean()) publishLiveResult(active);
        finishCaptures();
        for (var entry : archive.advance()) {
            var purpose = entry.key().roomEpoch().equals(roomEpoch.get())
                ? RecapDeliveryPurpose.LIVE_MATCH_END : RecapDeliveryPurpose.ARCHIVE_RESPONSE;
            for (UUID viewer : entry.audience()) {
                var player = server.getPlayerList().getPlayer(viewer);
                if (player != null) header(player, entry, purposes.getOrDefault(new TransferKey(viewer, entry.key()), purpose));
            }
        }
        purposes.keySet().removeIf(key -> !archive.contains(key.recap()));
        transfers.tick();
        pages.tick();
    }

    private void publishLiveResult(GameSession session) {
        long elapsed = Math.max(0, session.currentTick() - session.matchEnd().startedTick());
        var plan = ((net.methanium.veiled.server.match.MinecraftPresentation) session.presentation()).matchEndPlan();
        var schedule = session.matchEnd().schedule();
        String hash = plan.contentHash();
        var recap = plan.recap();
        var recipients = new LinkedHashMap<UUID, UUID>();
        session.players().forEach(player -> recipients.put(player.id(), null));
        observers.entries().stream().filter(entry -> entry.matchId().equals(session.matchId()))
            .forEach(entry -> recipients.put(entry.playerId(), entry.observerSessionId()));
        recipients.forEach((id, admission) -> {
            var player = server.getPlayerList().getPlayer(id);
            if (player == null || !ServerPlayNetworking.canSend(player, MatchEndPayload.TYPE)) return;
            var previous = liveDeliveries.get(player);
            boolean first = previous == null || !previous.match().equals(session.matchId().value())
                || !Objects.equals(previous.admission(), admission) || !previous.hash().equals(hash);
            var purpose = first ? admission == null && elapsed <= 1 ? MatchEndPayload.Purpose.LIVE : MatchEndPayload.Purpose.RESUME : previous.purpose();
            liveDeliveries.put(player, new LiveDelivery(session.matchId().value(), admission, hash, purpose));
            var personal = admission != null ? net.methanium.veiled.presentation.recap.model.PersonalResult.OBSERVER
                : plan.personalResult(id);
            packets.send(player, new MatchEndPayload(roomEpoch.get(), session.matchId().value(), admission,
                elapsed, schedule.titleOffset(), schedule.firstEntryOffset(), schedule.entryGapTicks(), schedule.durationTicks(),
                plan.recap().story().subtitles().size(), plan.complete(), hash, personal, recap.winningTeam(), purpose));
            if (first) sendLiveContent(player, session, admission);
        });
    }

    public void completeLivePresentation(GameSession session) {
        if (session.finished() && !session.matchEnd().terminationAdmitted() && session.matchEnd().plan() != null
                && session.phase() == MatchPhase.GAME_END) publishLiveResult(session);
    }

    public void requestLiveContent(ServerPlayer player, RequestMatchEndContentPayload request) {
        var session = currentSession.get();
        var delivery = liveDeliveries.get(player);
        if (session == null || terminating.getAsBoolean() || session.phase() != MatchPhase.GAME_END
                || session.matchEnd().plan() == null || !roomEpoch.get().equals(request.room())
                || !session.matchId().value().equals(request.match()) || delivery == null
                || !Objects.equals(delivery.admission(), request.admission()) || !delivery.hash().equals(request.contentHash())) return;
        boolean authorized = request.admission() == null ? session.findPlayer(player.getUUID()) != null
            : observers.entries().stream().anyMatch(entry -> entry.playerId().equals(player.getUUID())
                && entry.matchId().equals(session.matchId()) && entry.observerSessionId().equals(request.admission()));
        if (!authorized) return;
        long tick = server.getTickCount();
        Long previous = liveRequestedAt.get(player);
        if (previous != null && tick - previous < 20) return;
        liveRequestedAt.put(player, tick);
        sendLiveContent(player, session, request.admission());
    }

    private void sendLiveContent(ServerPlayer player, GameSession session, UUID admission) {
        var plan = ((net.methanium.veiled.server.match.MinecraftPresentation) session.presentation()).matchEndPlan();
        packets.send(player, new MatchEndContentPayload(roomEpoch.get(), session.matchId().value(),
            admission, plan.contentHash(), plan.content()));
    }

    public void connected(ServerPlayer player) {
        var entry = archive.latest(player.getUUID());
        if (entry != null) header(player, entry, RecapDeliveryPurpose.ARCHIVE_RESPONSE);
    }

    public void disconnected(UUID player) {
        liveDeliveries.keySet().removeIf(connection -> connection.getUUID().equals(player));
        liveRequestedAt.keySet().removeIf(connection -> connection.getUUID().equals(player));
        requestedAt.remove(player);
        purposes.keySet().removeIf(key -> key.player().equals(player));
        transfers.disconnected(player);
        pages.disconnected(player);
    }

    public void request(ServerPlayer player, RequestRecapPayload request) {
        var entry = archive.find(request.key(), player.getUUID());
        if (entry == null || entry.revision() != request.revision()) {
            unavailable(player, request, RecapUnavailableReason.EXPIRED); return;
        }
        long now = server.getTickCount();
        var previous = requestedAt.get(player.getUUID());
        if (previous != null && now - previous < 20) { unavailable(player, request, RecapUnavailableReason.BUSY); return; }
        requestedAt.put(player.getUUID(), now);
        if (entry.state() != MatchRecapArchive.State.READY) {
            var result = archive.retry(entry);
            if (result != MatchRecapArchive.RetryResult.ALREADY_READY) {
                unavailable(player, request, result == MatchRecapArchive.RetryResult.NOT_RETRYABLE
                    ? RecapUnavailableReason.FAILED : RecapUnavailableReason.NOT_READY);
                return;
            }
        }
        if (entry.legacy() == null) {
            if (ServerPlayNetworking.canSend(player, RecapArchiveManifestPayload.TYPE)) pages.start(player, entry, request);
            else unavailable(player, request, RecapUnavailableReason.UNSUPPORTED);
            return;
        }
        if (!transfers.start(player, entry, request)) unavailable(player, request, RecapUnavailableReason.BUSY);
    }

    public void requestPage(ServerPlayer player, RequestRecapPagePayload request) {
        pages.request(player, request);
    }

    private void header(ServerPlayer player, MatchRecapArchive.Entry entry, RecapDeliveryPurpose purpose) {
        if (!ServerPlayNetworking.canSend(player, RecapAvailablePayload.TYPE)) return;
        purposes.put(new TransferKey(player.getUUID(), entry.key()), purpose);
        packets.send(player, new RecapAvailablePayload(entry.key(), RecapProtocol.SCHEMA_VERSION,
            entry.revision(), entry.sequence(), purpose, entry.result(player.getUUID()), entry.winner(),
            entry.aborted(), entry.state() == MatchRecapArchive.State.READY
                && (entry.legacy() != null || ServerPlayNetworking.canSend(player, RecapArchiveManifestPayload.TYPE))));
    }

    private void unavailable(ServerPlayer player, RequestRecapPayload request, RecapUnavailableReason reason) {
        packets.send(player, new RecapUnavailablePayload(request.key(), request.revision(), request.requestId(), reason));
    }
    public java.util.concurrent.CompletableFuture<Void> drain() {
        transfers.close();
        pages.close();
        var captures = pendingCaptures.entrySet().stream().map(entry -> {
            var pending = entry.getValue();
            return new MatchRecapArchive.DetachedCapture(entry.getKey(), pending.audience(), pending.projection(), pending.result());
        }).toList();
        pendingCaptures.clear();
        purposes.clear();
        requestedAt.clear();
        return archive.drain(captures);
    }

    @Override public void close() { drain(); }
}
