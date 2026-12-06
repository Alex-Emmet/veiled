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
    private final Map<UUID, Long> requestedAt = new HashMap<>();
    private final Map<TransferKey, NoticeAttempt> notices = new LinkedHashMap<>();
    private final Set<RecapKey> liveCaptures = new HashSet<>();
    private final Set<TransferKey> archiveOnly = new HashSet<>();
    private final Map<UUID, net.minecraft.network.Connection> initializedConnections = new HashMap<>();

    private record NoticeAttempt(long revision, long retryAtTick, long expiresAtTick, boolean live) {}
    public sealed interface CaptureReceipt permits AcceptedRecap, NotRequired {}
    public record AcceptedRecap(RecapKey key, FinalMatchProjection.Identity projectionIdentity) implements CaptureReceipt {}
    public enum NotRequired implements CaptureReceipt { INSTANCE }

    private record LiveDelivery(UUID match, UUID admission, String hash, MatchEndPayload.Purpose purpose, boolean contentSent) {}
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
        try {
            var transferContext = new RecapTransferContext(server, archive, assets, packets);
            transfers = new RecapLegacyTransfers(transferContext);
            pages = new RecapPageTransfers(transferContext);
        } catch (RuntimeException | Error failure) {
            net.methanium.veiled.server.assembly.FailedConstructionCleanup.retainStorage(server, archive.drain());
            throw failure;
        }
    }

    public java.util.concurrent.CompletableFuture<FinalMatchProjection.Compact> prepareCompact(FinalMatchProjection projection) {
        return archive.prepareCompact(projection);
    }

    public CaptureReceipt capture(GameSession session) {
        if (!session.historySealed()) return NotRequired.INSTANCE;
        var presentation = (net.methanium.veiled.server.match.MinecraftPresentation) session.presentation();
        var projection = presentation.projection();
        if (projection == null) throw new IllegalStateException("Final recap projection is unavailable");
        var receipt = presentation.recapAcceptance();
        if (receipt == null) return captureFrozen(session, projection);
        if (!receipt.key().equals(projectionKey(session, projection))
                || !receipt.projectionIdentity().equals(projection.identity()))
            throw new IllegalStateException("Recap receipt belongs to another projection");
        return receipt;
    }

    public AcceptedRecap captureFrozen(GameSession session, FinalMatchProjection projection) {
        if (!server.isSameThread()) throw new IllegalStateException("Recap admission requires server thread");
        if (session.phase() != MatchPhase.GAME_END)
            throw new IllegalStateException("Frozen terminal projection required");

        var key = projectionKey(session, projection);
        Set<UUID> audience = new HashSet<>();
        session.players().forEach(player -> audience.add(player.id()));
        audience.addAll(observers.recapAudience(session.matchId()));
        archive.capture(key, projection, audience);
        if (currentSession.get() == session) liveCaptures.add(key);
        observers.forgetRecapAudience(session.matchId());
        return new AcceptedRecap(key, projection.identity());
    }

    private RecapKey projectionKey(GameSession session, FinalMatchProjection projection) {
        var identity = projection.identity();
        if (!identity.match().equals(session.matchId().value()) || !identity.room().equals(roomEpoch.get()))
            throw new IllegalStateException("Projection belongs to another owner");
        return new RecapKey(identity.room(), identity.match());
    }

    public void tick() {
        var active = currentSession.get();
        if (active == null || active.phase() != MatchPhase.GAME_END) { liveDeliveries.clear(); liveRequestedAt.clear(); }
        if (active != null && active.phase() == MatchPhase.GAME_END && active.matchEnd().plan() != null
                && !terminating.getAsBoolean()) publishLiveResult(active);
        long now = server.getTickCount();
        for (var entry : archive.advance()) {
            boolean live = liveCaptures.contains(entry.key());
            for (UUID viewer : entry.audience()) {
                var key = new TransferKey(viewer, entry.key());
                var previous = notices.get(key);
                boolean pendingLive = !archiveOnly.contains(key) && (live || previous != null && previous.live());
                notices.put(key, new NoticeAttempt(entry.revision(), now, now + 200, pendingLive));
            }
        }
        var retained = archive.entries().stream().map(MatchRecapArchive.Entry::key).collect(java.util.stream.Collectors.toSet());
        liveCaptures.retainAll(retained);
        archiveOnly.removeIf(key -> !retained.contains(key.recap()) && (active == null
            || !key.recap().matchId().equals(active.matchId().value()) || !key.recap().roomEpoch().equals(roomEpoch.get())));
        deliverNotices(now);
        transfers.tick();
        pages.tick();
    }

    private void deliverNotices(long now) {
        var iterator = notices.entrySet().iterator();
        while (iterator.hasNext()) {
            var pending = iterator.next();
            var key = pending.getKey();
            var attempt = pending.getValue();
            var entry = archive.find(key.recap(), key.player());
            if (entry == null || entry.revision() != attempt.revision() || now >= attempt.expiresAtTick()) {
                iterator.remove();
                continue;
            }
            if (now < attempt.retryAtTick()) continue;

            var player = server.getPlayerList().getPlayer(key.player());
            if (player == null || initializedConnections.get(key.player()) != connection(player)) continue;
            boolean live = attempt.live() && !archiveOnly.contains(key) && entry.key().roomEpoch().equals(roomEpoch.get());
            try {
                header(player, entry, live ? RecapDeliveryPurpose.LIVE_MATCH_END : RecapDeliveryPurpose.ARCHIVE_RESPONSE);
                iterator.remove();
            } catch (RuntimeException failure) {
                pending.setValue(new NoticeAttempt(attempt.revision(), now + 20, attempt.expiresAtTick(), attempt.live()));
                net.methanium.veiled.Veiled.LOGGER.debug("Could not send recap notice to {}", key.player(), failure);
            }
        }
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
            if (player == null || initializedConnections.get(id) != connection(player)
                    || !ServerPlayNetworking.canSend(player, MatchEndPayload.TYPE)) return;
            var previous = liveDeliveries.get(player);
            boolean first = previous == null || !previous.match().equals(session.matchId().value())
                || !Objects.equals(previous.admission(), admission) || !previous.hash().equals(hash);
            var purpose = first ? admission == null && elapsed <= 1 ? MatchEndPayload.Purpose.LIVE : MatchEndPayload.Purpose.RESUME : previous.purpose();
            boolean contentSent = !first && previous.contentSent();
            try {
                var personal = admission != null ? net.methanium.veiled.presentation.recap.model.PersonalResult.OBSERVER
                    : plan.personalResult(id);
                packets.send(player, new MatchEndPayload(roomEpoch.get(), session.matchId().value(), admission,
                    elapsed, schedule.titleOffset(), schedule.firstEntryOffset(), schedule.entryGapTicks(), schedule.durationTicks(),
                    plan.recap().story().subtitles().size(), plan.complete(), hash, personal, recap.winningTeam(), purpose));
                if (!contentSent) {
                    liveDeliveries.put(player, new LiveDelivery(session.matchId().value(), admission, hash, purpose, false));
                    if (ServerPlayNetworking.canSend(player, MatchEndContentPayload.TYPE)) {
                        sendLiveContent(player, session, admission);
                        liveDeliveries.put(player, new LiveDelivery(session.matchId().value(), admission, hash, purpose, true));
                    }
                }
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.debug("Could not send live match result to {}", id, failure);
            }
        });
    }

    public void publishTerminalResult(GameSession session) {
        if (currentSession.get() == session && session.phase() == MatchPhase.GAME_END
                && session.matchEnd().plan() != null) publishLiveResult(session);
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
        var currentConnection = connection(player);
        boolean alreadyInitialized = initializedConnections.get(player.getUUID()) == currentConnection;
        var active = currentSession.get();
        if (!alreadyInitialized) {
            if (active != null && terminating.getAsBoolean()) {
                archiveOnly.add(new TransferKey(player.getUUID(), new RecapKey(roomEpoch.get(), active.matchId().value())));
            }
            for (var capture : liveCaptures) {
                if (archive.find(capture, player.getUUID()) == null) continue;
                var key = new TransferKey(player.getUUID(), capture);
                boolean live = active != null && !terminating.getAsBoolean() && capture.matchId().equals(active.matchId().value())
                    && capture.roomEpoch().equals(roomEpoch.get());
                if (live) archiveOnly.remove(key);
                else archiveOnly.add(key);
            }
        }
        var entry = archive.latest(player.getUUID());
        if (entry == null) {
            initializedConnections.put(player.getUUID(), currentConnection);
            return;
        }
        var key = new TransferKey(player.getUUID(), entry.key());
        boolean live = liveCaptures.contains(entry.key()) && !archiveOnly.contains(key)
            && entry.key().roomEpoch().equals(roomEpoch.get());
        header(player, entry, live ? RecapDeliveryPurpose.LIVE_MATCH_END : RecapDeliveryPurpose.ARCHIVE_RESPONSE);
        initializedConnections.put(player.getUUID(), currentConnection);
    }

    public void disconnected(UUID player) {
        initializedConnections.remove(player);
        liveDeliveries.keySet().removeIf(connection -> connection.getUUID().equals(player));
        liveRequestedAt.keySet().removeIf(connection -> connection.getUUID().equals(player));
        requestedAt.remove(player);
        transfers.disconnected(player);
        pages.disconnected(player);
    }

    private static net.minecraft.network.Connection connection(ServerPlayer player) {
        return ((net.methanium.veiled.mixin.hosting.HostingCommonConnectionAccess) player.connection).veiled$connection();
    }

    public void request(ServerPlayer player, RequestRecapPayload request) {
        if (server.getPlayerList().getPlayer(player.getUUID()) != player) return;
        var entry = archive.find(request.key(), player.getUUID());
        if (entry == null || entry.revision() < request.revision()) {
            unavailable(player, request, RecapUnavailableReason.EXPIRED);
            return;
        }
        if (entry.revision() > request.revision()) {
            header(player, entry, RecapDeliveryPurpose.ARCHIVE_RESPONSE);
            return;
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
        if (entry.legacy(player.getUUID()) == null) {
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
        if (server.getPlayerList().getPlayer(player.getUUID()) != player || archive.find(entry.key(), player.getUUID()) != entry
                || !ServerPlayNetworking.canSend(player, RecapAvailablePayload.TYPE)) return;
        packets.send(player, new RecapAvailablePayload(entry.key(), RecapProtocol.SCHEMA_VERSION,
            entry.revision(), entry.sequence(), purpose, entry.result(player.getUUID()), entry.winner(),
            entry.aborted(), entry.state() == MatchRecapArchive.State.READY
                && (entry.legacy(player.getUUID()) != null || ServerPlayNetworking.canSend(player, RecapArchiveManifestPayload.TYPE))));
    }

    private void unavailable(ServerPlayer player, RequestRecapPayload request, RecapUnavailableReason reason) {
        packets.send(player, new RecapUnavailablePayload(request.key(), request.revision(), request.requestId(), reason));
    }
    public java.util.concurrent.CompletableFuture<Void> drain() {
        transfers.close();
        pages.close();
        requestedAt.clear();
        notices.clear();
        liveCaptures.clear();
        archiveOnly.clear();
        initializedConnections.clear();
        liveDeliveries.clear();
        liveRequestedAt.clear();
        return archive.drain();
    }

    @Override public void close() { drain(); }
}
