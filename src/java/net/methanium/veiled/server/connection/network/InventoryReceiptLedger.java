package net.methanium.veiled.server.connection.network;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.LongSupplier;
import net.methanium.veiled.game.items.item.transaction.ItemRequestIds;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Context;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family;
import net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload;

/** Connection-owned inventory receipts. Item outcomes stay in the item application's replay logs. */
final class InventoryReceiptLedger {
    static final int ORDINARY_CAPACITY = 512;
    static final int CLEANUP_CAPACITY = 128;

    enum State { PENDING, INVOKING, TERMINAL }

    static final class Entry {
        final UUID operation;
        final Family family;
        final Context context;
        final String fingerprint;
        final boolean cleanup;
        State state = State.PENDING;
        InventoryOperationResultPayload result;

        private Entry(UUID operation, Family family, Context context, String fingerprint, boolean cleanup) {
            this.operation = operation;
            this.family = family;
            this.context = context;
            this.fingerprint = fingerprint;
            this.cleanup = cleanup;
        }
    }

    sealed interface Lookup {
        record Unknown() implements Lookup {}
        record Known(Entry entry) implements Lookup {}
        // Expired, untimed or reused with a different command.
        record Refused() implements Lookup {}
    }

    private final Map<UUID, Entry> entries = new HashMap<>();
    private final LongSupplier wallMillis;
    private long watermark;

    InventoryReceiptLedger() {
        this(ItemRequestIds::nowMillis);
    }

    InventoryReceiptLedger(LongSupplier wallMillis) {
        this.wallMillis = Objects.requireNonNull(wallMillis);
    }

    Lookup lookup(UUID operation, Family family, String fingerprint) {
        advance();
        if (!ItemRequestIds.retained(operation, watermark)) return new Lookup.Refused();
        Entry entry = entries.get(operation);
        if (entry == null) return new Lookup.Unknown();
        // An abandonment tombstone carries no command and answers every later arrival of its ID.
        if (entry.fingerprint == null) return new Lookup.Known(entry);
        return entry.family == family && entry.fingerprint.equals(fingerprint) ? new Lookup.Known(entry) : new Lookup.Refused();
    }

    Entry find(UUID operation) {
        advance();
        return ItemRequestIds.retained(operation, watermark) ? entries.get(operation) : null;
    }

    // Unexpired entries are never evicted, so a full reserve refuses new work instead of forgetting a receipt.
    Entry reserve(UUID operation, Family family, Context context, String fingerprint, boolean cleanup) {
        advance();
        if (!ItemRequestIds.retained(operation, watermark) || entries.containsKey(operation)) {
            throw new IllegalStateException("Inventory operation cannot be reserved");
        }
        long used = entries.values().stream().filter(entry -> entry.cleanup == cleanup).count();
        if (used >= (cleanup ? CLEANUP_CAPACITY : ORDINARY_CAPACITY)) return null;
        Entry entry = new Entry(operation, family, context, fingerprint, cleanup);
        entries.put(operation, entry);
        return entry;
    }

    InventoryOperationResultPayload abandon(UUID operation, Family family, Context context) {
        Entry entry = find(operation);
        if (entry == null) {
            if (!ItemRequestIds.retained(operation, watermark)) {
                return new InventoryOperationResultPayload(family, context, operation, InventoryOperationResultPayload.Status.UNKNOWN, null);
            }
            entry = reserve(operation, family, context, null, true);
            if (entry == null) return null;
        }
        if (entry.state == State.TERMINAL) return entry.result;
        if (entry.state == State.INVOKING) return complete(entry, new InventoryOperationResultPayload.Outcome(
            InventoryOperationResultPayload.Status.FAULTED, "error.veiled.inventory.faulted"));
        return complete(entry, new InventoryOperationResultPayload.Outcome(InventoryOperationResultPayload.Status.ABANDONED, null));
    }

    InventoryOperationResultPayload complete(Entry entry, InventoryOperationResultPayload.Outcome outcome) {
        if (entry.state == State.TERMINAL) throw new IllegalStateException("Inventory operation already completed");
        entry.state = State.TERMINAL;
        entry.result = new InventoryOperationResultPayload(entry.family, entry.context, entry.operation,
            outcome.status(), outcome.messageKey());
        return entry.result;
    }

    int size() {
        advance();
        return entries.size();
    }

    private void advance() {
        watermark = Math.max(watermark, wallMillis.getAsLong());
        entries.values().removeIf(entry -> ItemRequestIds.expired(entry.operation, watermark));
    }
}
