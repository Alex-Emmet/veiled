package net.methanium.veiled.server.connection.network;

import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Context;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family;
import net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload;
import net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload.Outcome;
import net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload.Status;
import net.methanium.veiled.network.payload.inventory.InventoryOutcomePayload;

/** Orders wire admission, receipt lookup, first-arrival capture, fresh-work admission and execution. */
final class InventoryRequestAdmission {
    static final int FULL_RETRY_TICKS = 20;

    record Steps(IntConsumer deferred, Consumer<InventoryOperationResultPayload> send,
            BiConsumer<InventoryOperationResultPayload, Boolean> publish, BooleanSupplier capture, Supplier<Outcome> execute) {}

    private InventoryRequestAdmission() {}

    static void submit(InventoryReceiptLedger ledger, ParticipantIngressBudget ingress, ParticipantIngressBudget fresh,
            long tick, Family family, Context context, UUID operation, Supplier<String> fingerprint, Steps steps) {
        if (!ingress.spend(tick)) {
            steps.deferred().accept(ingress.retryAfterTicks(tick));
            return;
        }

        String canonical = fingerprint.get();
        var lookup = ledger.lookup(operation, family, canonical);
        InventoryReceiptLedger.Entry entry;
        switch (lookup) {
            case InventoryReceiptLedger.Lookup.Refused ignored -> {
                steps.send().accept(new InventoryOperationResultPayload(family, context, operation, Status.REJECTED,
                    "error.veiled.inventory.conflict"));
                return;
            }
            case InventoryReceiptLedger.Lookup.Known known when known.entry().state == InventoryReceiptLedger.State.TERMINAL -> {
                steps.publish().accept(known.entry().result, true);
                return;
            }
            case InventoryReceiptLedger.Lookup.Known known when known.entry().state == InventoryReceiptLedger.State.INVOKING -> {
                steps.send().accept(ledger.complete(known.entry(), new Outcome(Status.FAULTED, "error.veiled.inventory.faulted")));
                return;
            }
            case InventoryReceiptLedger.Lookup.Known known -> entry = known.entry();
            case InventoryReceiptLedger.Lookup.Unknown ignored -> {
                entry = ledger.reserve(operation, family, context, canonical, fresh == null);
                if (entry == null) {
                    steps.deferred().accept(FULL_RETRY_TICKS);
                    return;
                }
                if (!steps.capture().getAsBoolean()) {
                    steps.publish().accept(ledger.complete(entry, Outcome.rejected("error.veiled.inventory.rejected")), false);
                    return;
                }
            }
        }

        // Control work already spent its single control credit at ingress.
        if (fresh != null && !fresh.spend(tick)) {
            steps.deferred().accept(fresh.retryAfterTicks(tick));
            return;
        }

        entry.state = InventoryReceiptLedger.State.INVOKING;
        Outcome outcome;
        try {
            outcome = steps.execute().get();
        } catch (net.methanium.veiled.game.session.error.GameRuleException rejected) {
            outcome = Outcome.rejected("error.veiled.inventory.rejected");
        } catch (RuntimeException fault) {
            net.methanium.veiled.Veiled.LOGGER.error("Inventory operation {} failed", family, fault);
            outcome = new Outcome(Status.FAULTED, "error.veiled.inventory.faulted");
        } catch (LinkageError fault) {
            ledger.complete(entry, new Outcome(Status.FAULTED, "error.veiled.inventory.faulted"));
            throw fault;
        }

        // The receipt is terminal before publication, so a publication failure never reopens the command.
        var result = ledger.complete(entry, outcome);
        try {
            steps.publish().accept(result, false);
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Could not publish inventory operation {}", family, failure);
        }
    }

    static void query(InventoryReceiptLedger ledger, ParticipantIngressBudget control, long tick,
            InventoryOutcomePayload query, IntConsumer deferred, Consumer<InventoryOperationResultPayload> send) {
        if (!control.spend(tick)) {
            deferred.accept(control.retryAfterTicks(tick));
            return;
        }
        if (query.abandon()) {
            var result = ledger.abandon(query.operationId(), query.family(), query.context());
            if (result == null) deferred.accept(FULL_RETRY_TICKS);
            else send.accept(result);
            return;
        }
        var entry = ledger.find(query.operationId());
        if (entry == null) {
            send.accept(new InventoryOperationResultPayload(query.family(), query.context(), query.operationId(), Status.UNKNOWN, null));
        } else if (entry.state == InventoryReceiptLedger.State.TERMINAL) {
            send.accept(entry.result);
        }
    }
}
