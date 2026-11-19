package net.methanium.veiled.server.recap;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.*;
import net.methanium.veiled.network.recap.RecapCodec;
import net.methanium.veiled.presentation.recap.model.*;

/** Bounded terminal archive. Entries contain values only, never sessions or world objects. */
public final class MatchRecapArchive implements AutoCloseable {
    public record BallotHistory(List<net.methanium.veiled.game.history.RecordedFact<net.methanium.veiled.game.history.meeting.BallotCheckpointRecord>> checkpoints,
            List<net.methanium.veiled.game.history.RecordedFact<net.methanium.veiled.game.history.meeting.VoteLockedRecord>> locks,
            List<net.methanium.veiled.game.history.RecordedFact<net.methanium.veiled.game.history.meeting.BallotCloseRecord>> closes,
            List<net.methanium.veiled.game.history.RecordedFact<net.methanium.veiled.game.history.meeting.VoteOutcomeRecord>> outcomes) {
        public BallotHistory { checkpoints = List.copyOf(checkpoints); locks = List.copyOf(locks); closes = List.copyOf(closes); outcomes = List.copyOf(outcomes); }
    }
    public enum State { PREPARING, READY, FAILED }
    public static final class Entry {
        private final RecapKey key;
        private final MatchRecap recap;
        private final Set<UUID> audience;
        private final long sequence;
        private boolean projectionFailed;
        private BallotHistory ballots;
        private CompletableFuture<Encoded> encoding;
        private Entry(RecapKey key, MatchRecap recap, Set<UUID> audience, long sequence) {
            this.key = key; this.recap = recap; this.audience = Set.copyOf(audience); this.sequence = sequence;
        }
        public RecapKey key() { return key; }
        public MatchRecap recap() { return recap; }
        public Set<UUID> audience() { return audience; }
        public long sequence() { return sequence; }
        public BallotHistory ballots() { return ballots; }
        public State state() { return !encoding.isDone() ? State.PREPARING : encoding.isCompletedExceptionally() ? State.FAILED : State.READY; }
        public Encoded encoded() { return state() == State.READY ? encoding.join() : null; }
        public PersonalResult result(UUID viewer) {
            return recap.players().stream().filter(player -> player.id().equals(viewer)).map(RecapPlayer::result)
                .findFirst().orElse(PersonalResult.OBSERVER);
        }
    }
    public static final class Encoded {
        private final byte[] bytes;
        private final String hash;
        private Encoded(byte[] bytes, String hash) { this.bytes = bytes; this.hash = hash; }
        public int size() { return bytes.length; }
        public String hash() { return hash; }
        public byte[] fragment(int index, int fragmentSize) {
            int offset = Math.multiplyExact(index, fragmentSize);
            if (offset < 0 || offset >= bytes.length) throw new IllegalArgumentException("Invalid fragment index");
            return Arrays.copyOfRange(bytes, offset, Math.min(bytes.length, offset + fragmentSize));
        }
    }
    private static final int MAX_ENTRIES = 8;
    private final LinkedHashMap<RecapKey, Entry> entries = new LinkedHashMap<>();
    private final ExecutorService worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(2), runnable -> {
            var thread = new Thread(runnable, "Veiled-Recap-Encoder"); thread.setDaemon(true); return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
    private long sequence;

    public Entry capture(RecapKey key, MatchRecap recap, Set<UUID> audience) {
        return capture(key, recap, audience, false);
    }
    public Entry capture(RecapKey key, MatchRecap recap, Set<UUID> audience, boolean projectionFailed) {
        return capture(key, recap, audience, projectionFailed, new BallotHistory(List.of(), List.of(), List.of(), List.of()));
    }
    public Entry capture(RecapKey key, MatchRecap recap, Set<UUID> audience, boolean projectionFailed, BallotHistory ballots) {
        var old = entries.get(key);
        if (old != null) return old;
        if (!key.matchId().equals(recap.matchId())) throw new IllegalArgumentException("Recap key mismatch");
        var entry = new Entry(key, recap, audience, ++sequence);
        entry.projectionFailed = projectionFailed;
        entry.ballots = Objects.requireNonNull(ballots);
        entries.put(key, entry);
        if (projectionFailed) entry.encoding = CompletableFuture.failedFuture(new IllegalStateException("Recap projection failed"));
        else encode(entry);
        while (entries.size() > MAX_ENTRIES) {
            var removed = entries.remove(entries.keySet().iterator().next()); removed.encoding.cancel(false);
        }
        return entry;
    }
    public Entry find(RecapKey key, UUID viewer) {
        var entry = entries.get(key); return entry != null && entry.audience.contains(viewer) ? entry : null;
    }
    public Entry latest(UUID viewer) {
        return entries.values().stream().filter(entry -> entry.audience.contains(viewer))
            .max(Comparator.comparingLong(Entry::sequence)).orElse(null);
    }
    public List<Entry> entries() { return List.copyOf(entries.values()); }
    public enum RetryResult { STARTED, ALREADY_PREPARING, ALREADY_READY, NOT_RETRYABLE }
    public RetryResult retry(Entry entry) {
        if (entry.projectionFailed || entries.get(entry.key) != entry) return RetryResult.NOT_RETRYABLE;
        if (entry.state() == State.READY) return RetryResult.ALREADY_READY;
        if (entry.state() == State.PREPARING) return RetryResult.ALREADY_PREPARING;
        encode(entry);
        return RetryResult.STARTED;
    }
    private void encode(Entry entry) {
        try {
            entry.encoding = CompletableFuture.supplyAsync(() -> {
                byte[] bytes = RecapCodec.encode(entry.recap);
                try {
                    return new Encoded(bytes, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
                } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
            }, worker);
        } catch (RejectedExecutionException busy) { entry.encoding = CompletableFuture.failedFuture(busy); }
    }
    @Override public void close() { worker.shutdownNow(); entries.clear(); }
}
