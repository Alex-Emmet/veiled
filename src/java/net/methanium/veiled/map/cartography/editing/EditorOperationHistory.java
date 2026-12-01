package net.methanium.veiled.map.cartography.editing;

import java.util.*;

/** Recent outcomes plus fixed-size tombstones. Expired IDs can never execute again. */
public final class EditorOperationHistory {
    public record Outcome(boolean accepted, long revision) {}
    private static final int RECENT = 4096, BITS = 1 << 20;
    private record Receipt(Outcome outcome, String fingerprint) {}

    private final Map<UUID, Receipt> outcomes = new LinkedHashMap<>();
    private final BitSet seen = new BitSet(BITS);
    private long latestRevision;
    private UUID pending;
    private String pendingFingerprint;

    public boolean begin(UUID id) {
        return begin(id, null);
    }

    public boolean begin(UUID id, String fingerprint) {
        if (pending != null || get(id) != null) return false;
        pending = id;
        pendingFingerprint = fingerprint;
        return true;
    }

    public boolean pending(UUID id) {
        return id.equals(pending);
    }

    public Outcome get(UUID id) {
        if (pending(id)) return null;
        var receipt = outcomes.get(id);
        if (receipt != null) return receipt.outcome();
        for (int bit : bits(id)) if (!seen.get(bit)) return null;
        // A false positive rejects a new edit rather than risking a duplicate mutation.
        return new Outcome(false, latestRevision);
    }
    public boolean matches(UUID id, String fingerprint) {
        if (pending(id)) return Objects.equals(pendingFingerprint, fingerprint);
        var receipt = outcomes.get(id);
        return receipt == null || Objects.equals(receipt.fingerprint(), fingerprint);
    }

    public Outcome complete(UUID id, boolean accepted, long revision) {
        return complete(id, accepted, revision, null);
    }

    public Outcome complete(UUID id, boolean accepted, long revision, String fingerprint) {
        var previous = get(id); if (previous != null) return previous;
        if (pending(id)) {
            pending = null;
            pendingFingerprint = null;
        }
        latestRevision = Math.max(latestRevision, revision);
        for (int bit : bits(id)) seen.set(bit);
        var outcome = new Outcome(accepted, revision);
        outcomes.put(id, new Receipt(outcome, fingerprint));
        if (outcomes.size() > RECENT) outcomes.remove(outcomes.keySet().iterator().next());
        return outcome;
    }
    public Outcome recover(UUID id, long revision) { return complete(id, false, revision); }
    private static int[] bits(UUID id) {
        long a = id.getMostSignificantBits(), b = id.getLeastSignificantBits();
        a ^= a >>> 33; a *= 0xff51afd7ed558ccdl; a ^= a >>> 33;
        b ^= b >>> 33; b *= 0xc4ceb9fe1a85ec53l; b ^= b >>> 33;
        return new int[] {(int) a & (BITS - 1), (int) b & (BITS - 1), (int) (a + b) & (BITS - 1), (int) (a + 3 * b) & (BITS - 1)};
    }
}
