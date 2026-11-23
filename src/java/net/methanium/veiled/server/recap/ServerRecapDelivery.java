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
    private final AssetSendScheduler assets;
    private final net.methanium.veiled.server.presentation.MatchPacketSender packets;
    private final MinecraftServer server;
    private final MatchRecapArchive archive = new MatchRecapArchive();
    private record PendingCapture(FinalMatchProjection projection, Set<UUID> audience,
            java.util.concurrent.CompletableFuture<FinalMatchProjection.Result> result) {}
    private final Map<RecapKey, PendingCapture> pendingCaptures = new LinkedHashMap<>();
    private final Map<RecapKey, MatchRecapArchive.State> published = new HashMap<>();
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
        this.observers = observers; this.assets = assets; this.packets = packets;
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
        if (pendingCaptures.containsKey(key) || archive.entries().stream().anyMatch(entry -> entry.key().equals(key))) return;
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
                    result.recapFailure() != null, result.ballots());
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
        for (var entry : archive.entries()) {
            var state = entry.state();
            if (published.put(entry.key(), state) == state) continue;
            for (UUID viewer : entry.audience()) {
                var player = server.getPlayerList().getPlayer(viewer);
                if (player != null) header(player, entry, purposes.getOrDefault(new TransferKey(viewer, entry.key()), RecapDeliveryPurpose.LIVE_MATCH_END));
            }
        }
        published.keySet().removeIf(key -> archive.entries().stream().noneMatch(entry -> entry.key().equals(key)));
        purposes.keySet().removeIf(key -> !published.containsKey(key.recap()));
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
        liveRequestedAt.keySet().removeIf(connection -> connection.getUUID().equals(player)); requestedAt.remove(player); purposes.keySet().removeIf(key -> key.player().equals(player)); }

    public void request(ServerPlayer player, RequestRecapPayload request) {
        var entry = archive.find(request.key(), player.getUUID());
        if (entry == null || entry.recap().revision() != request.revision()) {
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
        var data = entry.encoded(); int size = RecapProtocol.LIMITS.maxFragmentBytes();
        int count = (data.size() + size - 1) / size;
        int[] index = {0};
        var transferKey = new TransferKey(player.getUUID(), request.key());
        assets.cancel(transferKey);
        boolean accepted = assets.offer(transferKey, player,
            () -> Math.min(size, data.size() - index[0] * size) + 256,
            () -> {
                // Retention can expire while a transfer waits in the optional-asset queue.
                if (archive.find(request.key(), player.getUUID()) != entry) return false;
                int next = index[0]++;
                packets.send(player, new RecapFragmentPayload(request.key(), request.revision(), request.requestId(),
                    data.hash(), next, data.fragment(next, size)));
                return index[0] < count;
            });
        if (!accepted) { unavailable(player, request, RecapUnavailableReason.BUSY); return; }
        packets.send(player, new RecapManifestPayload(request.key(), request.revision(), request.requestId(), data.hash(), count, data.size()));
    }

    private void header(ServerPlayer player, MatchRecapArchive.Entry entry, RecapDeliveryPurpose purpose) {
        if (!ServerPlayNetworking.canSend(player, RecapAvailablePayload.TYPE)) return;
        purposes.put(new TransferKey(player.getUUID(), entry.key()), purpose);
        var recap = entry.recap();
        packets.send(player, new RecapAvailablePayload(entry.key(), RecapProtocol.SCHEMA_VERSION,
            recap.revision(), entry.sequence(), purpose, entry.result(player.getUUID()), recap.winningTeam(),
            recap.aborted(), entry.state() == MatchRecapArchive.State.READY));
    }
    private void unavailable(ServerPlayer player, RequestRecapPayload request, RecapUnavailableReason reason) {
        packets.send(player, new RecapUnavailablePayload(request.key(), request.revision(), request.requestId(), reason));
    }
    @Override public void close() { archive.close(); pendingCaptures.clear(); published.clear(); purposes.clear(); requestedAt.clear(); }
}
