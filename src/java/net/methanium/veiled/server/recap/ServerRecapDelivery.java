package net.methanium.veiled.server.recap;

import java.util.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.history.BallotCheckpointRecord;
import net.methanium.veiled.game.history.BallotCloseRecord;
import net.methanium.veiled.game.history.VoteLockedRecord;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.VoteOutcomeRecord;
import net.methanium.veiled.network.recap.*;
import net.methanium.veiled.recap.model.RecapKey;
import net.methanium.veiled.server.GameManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Authorisation and delivery belong to the server adapter, not the result codec. */
public final class ServerRecapDelivery implements AutoCloseable {
    private record TransferKey(UUID player, RecapKey recap) {}
    private final GameManager manager;
    private final MinecraftServer server;
    private final MatchRecapArchive archive = new MatchRecapArchive();
    private final Map<RecapKey, MatchRecapArchive.State> published = new HashMap<>();
    private final Map<TransferKey, RecapDeliveryPurpose> purposes = new HashMap<>();
    private final Map<UUID, Long> requestedAt = new HashMap<>();

    public ServerRecapDelivery(GameManager manager, MinecraftServer server) { this.manager = manager; this.server = server; }

    public void capture(GameSession session, boolean shuttingDown) {
        if (!shuttingDown && session.phase() != MatchPhase.GAME_END) return;
        if (shuttingDown && session.phase() != MatchPhase.GAME_END) session.beginGameEnd();
        var key = new RecapKey(manager.roomEpoch(), session.matchId().value());
        if (archive.entries().stream().anyMatch(entry -> entry.key().equals(key))) return;
        if (session.sealedRecap() == null) session.sealRecapHistory();
        if (session.sealedRecap() == null) return;
        Set<UUID> audience = new HashSet<>();
        session.players().forEach(player -> audience.add(player.id()));
        audience.addAll(manager.observers().recapAudience(session.matchId()));
        var checkpoints = new LinkedHashMap<Long, RecordedFact<BallotCheckpointRecord>>();
        var locks = new ArrayList<RecordedFact<VoteLockedRecord>>();
        var closes = new ArrayList<RecordedFact<BallotCloseRecord>>();
        var outcomes = new ArrayList<RecordedFact<VoteOutcomeRecord>>();
        for (var fact : session.ledger().timeline()) {
            if (fact.value() instanceof BallotCheckpointRecord checkpoint)
                checkpoints.put(checkpoint.nominationId(), new RecordedFact<>(fact.id(), fact.context(), checkpoint));
            else if (fact.value() instanceof VoteLockedRecord lock) locks.add(new RecordedFact<>(fact.id(), fact.context(), lock));
            else if (fact.value() instanceof BallotCloseRecord close) closes.add(new RecordedFact<>(fact.id(), fact.context(), close));
            else if (fact.value() instanceof VoteOutcomeRecord outcome) outcomes.add(new RecordedFact<>(fact.id(), fact.context(), outcome));
        }
        archive.capture(key, session.sealedRecap(), audience, session.recapHistoryFailed(),
            new MatchRecapArchive.BallotHistory(List.copyOf(checkpoints.values()), locks, closes, outcomes));
        manager.observers().forgetRecapAudience(session.matchId());
    }

    public void tick() {
        var active = manager.session();
        if (active != null && active.sealedRecap() != null) capture(active, false);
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

    public void connected(ServerPlayer player) {
        var entry = archive.latest(player.getUUID());
        if (entry != null) header(player, entry, RecapDeliveryPurpose.ARCHIVE_RESPONSE);
    }

    public void disconnected(UUID player) { requestedAt.remove(player); purposes.keySet().removeIf(key -> key.player().equals(player)); }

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
        manager.assetSendScheduler().cancel(transferKey);
        boolean accepted = manager.assetSendScheduler().offer(transferKey, player,
            () -> Math.min(size, data.size() - index[0] * size) + 256,
            () -> {
                // Retention can expire while a transfer waits in the optional-asset queue.
                if (archive.find(request.key(), player.getUUID()) != entry) return false;
                int next = index[0]++;
                ServerPlayNetworking.send(player, new RecapFragmentPayload(request.key(), request.revision(), request.requestId(),
                    data.hash(), next, data.fragment(next, size)));
                return index[0] < count;
            });
        if (!accepted) { unavailable(player, request, RecapUnavailableReason.BUSY); return; }
        ServerPlayNetworking.send(player, new RecapManifestPayload(request.key(), request.revision(), request.requestId(), data.hash(), count, data.size()));
    }

    private void header(ServerPlayer player, MatchRecapArchive.Entry entry, RecapDeliveryPurpose purpose) {
        if (!ServerPlayNetworking.canSend(player, RecapAvailablePayload.TYPE)) return;
        purposes.put(new TransferKey(player.getUUID(), entry.key()), purpose);
        var recap = entry.recap();
        ServerPlayNetworking.send(player, new RecapAvailablePayload(entry.key(), RecapProtocol.SCHEMA_VERSION,
            recap.revision(), entry.sequence(), purpose, entry.result(player.getUUID()), recap.winningTeam(),
            recap.aborted(), entry.state() == MatchRecapArchive.State.READY));
    }
    private static void unavailable(ServerPlayer player, RequestRecapPayload request, RecapUnavailableReason reason) {
        ServerPlayNetworking.send(player, new RecapUnavailablePayload(request.key(), request.revision(), request.requestId(), reason));
    }
    @Override public void close() { archive.close(); published.clear(); purposes.clear(); requestedAt.clear(); }
}
