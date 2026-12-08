package net.methanium.veiled.game.items.item.transaction;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ItemCustodyService {
    public record CustodyEntry(UUID playerId, long acquiredTick, long releasedTick) {}

    private static final long RECENCY_TICKS = 6_000;
    private static final int RECENCY_DIVISOR = 12;
    private static final long MAX_WEIGHT = 1_000_000_000L;
    private static final long MAX_RECENCY = RECENCY_TICKS / RECENCY_DIVISOR;
    private final Map<UUID, List<CustodyEntry>> history = new HashMap<>();
    private final Map<UUID, CurrentPossession> current = new HashMap<>();
    private final Map<UUID, LinkedHashMap<UUID, FingerprintWeightSummary>> fingerprints = new HashMap<>();

    PreparedTransfer prepare(List<HolderChange> changes, long tick) {
        Map<UUID, CustodyEntry> released = new HashMap<>();
        Map<UUID, CurrentPossession> acquired = new HashMap<>();
        for (HolderChange change : changes) {
            if (change.previousHolder() != null) {
                CurrentPossession previous = current.get(change.itemId());
                released.put(change.itemId(), new CustodyEntry(previous.playerId(), previous.acquiredTick(), tick));
            }
            if (change.nextHolder() != null) {
                acquired.put(change.itemId(), new CurrentPossession(change.nextHolder(), tick));
            }
        }
        return new PreparedTransfer(released, acquired);
    }

    final class PreparedTransfer {
        private final Map<UUID, CustodyEntry> released;
        private final Map<UUID, CurrentPossession> acquired;

        private PreparedTransfer(Map<UUID, CustodyEntry> released, Map<UUID, CurrentPossession> acquired) {
            this.released = released;
            this.acquired = acquired;
        }

        void apply() {
            released.forEach((id, entry) -> {
                history.computeIfAbsent(id, ignored -> new ArrayList<>()).add(entry);
                addFingerprintInterval(id, entry);
                current.remove(id);
            });
            current.putAll(acquired);
        }
    }

    public List<CustodyEntry> history(UUID itemId) {
        return List.copyOf(history.getOrDefault(itemId, List.of()));
    }

    public List<CustodyEntry> historyIncludingCurrentHolder(UUID itemId, long currentTick) {
        List<CustodyEntry> result = new ArrayList<>(history(itemId));
        CurrentPossession possession = current.get(itemId);
        if (possession != null) {
            result.add(new CustodyEntry(possession.playerId(), possession.acquiredTick(), currentTick));
        }
        return List.copyOf(result);
    }

    /** Returns an independent map in first-holder encounter order. */
    public Map<UUID, Long> fingerprintWeights(UUID itemId, long tick) {
        Map<UUID, Long> weights = new LinkedHashMap<>();
        var summaries = fingerprints.get(itemId);
        if (summaries != null) {
            if (summaries.values().stream().allMatch(summary -> summary.supports(tick))) {
                summaries.forEach((holder, summary) -> weights.put(holder, summary.weightAt(tick)));
            } else {
                for (var entry : history.get(itemId)) {
                    weights.merge(entry.playerId(), weight(entry.acquiredTick(), entry.releasedTick(), tick), Math::max);
                }
            }
        }

        var possession = current.get(itemId);
        if (possession != null) {
            weights.merge(possession.playerId(), weight(possession.acquiredTick(), tick, tick), Math::max);
        }
        return weights;
    }

    void rebuildFingerprintWeights() {
        fingerprints.clear();
        history.forEach((id, entries) -> entries.forEach(entry -> addFingerprintInterval(id, entry)));
    }

    private void addFingerprintInterval(UUID itemId, CustodyEntry entry) {
        fingerprints.computeIfAbsent(itemId, ignored -> new LinkedHashMap<>())
            .computeIfAbsent(entry.playerId(), ignored -> new FingerprintWeightSummary()).add(entry);
    }

    private static long weight(long acquiredTick, long releasedTick, long tick) {
        long age = Math.max(0, tick - releasedTick);
        long recency = (RECENCY_TICKS - Math.min(RECENCY_TICKS, age)) / RECENCY_DIVISOR;
        return duration(acquiredTick, releasedTick) + recency;
    }

    private static long duration(long acquiredTick, long releasedTick) {
        return Math.min(MAX_WEIGHT - MAX_RECENCY, Math.max(1, releasedTick - acquiredTick));
    }

    private static final class FingerprintWeightSummary {
        private final long[] intercepts = new long[RECENCY_DIVISOR];
        private long maximumDuration;
        private long earliestRelease = Long.MAX_VALUE;
        private long latestRelease = Long.MIN_VALUE;

        FingerprintWeightSummary() {
            Arrays.fill(intercepts, Long.MIN_VALUE);
        }

        void add(CustodyEntry entry) {
            long release = entry.releasedTick();
            long duration = duration(entry.acquiredTick(), release);
            int residue = Math.floorMod(release, RECENCY_DIVISOR);
            long intercept = duration + Math.floorDiv(release, RECENCY_DIVISOR);
            intercepts[residue] = Math.max(intercepts[residue], intercept);
            maximumDuration = Math.max(maximumDuration, duration);
            earliestRelease = Math.min(earliestRelease, release);
            latestRelease = Math.max(latestRelease, release);
        }

        boolean supports(long tick) {
            // A wrapped signed age is clamped by the direct formula.
            return tick >= latestRelease && tick - earliestRelease >= 0;
        }

        long weightAt(long tick) {
            long quotient = Math.floorDiv(tick, RECENCY_DIVISOR);
            int residue = Math.floorMod(tick, RECENCY_DIVISOR);
            long best = maximumDuration;
            for (int releaseResidue = 0; releaseResidue < RECENCY_DIVISOR; releaseResidue++) {
                if (intercepts[releaseResidue] == Long.MIN_VALUE) continue;
                long candidate = intercepts[releaseResidue] + MAX_RECENCY - quotient - (releaseResidue < residue ? 1 : 0);
                best = Math.max(best, candidate);
            }
            return best;
        }
    }

    private record CurrentPossession(UUID playerId, long acquiredTick) {}
}
