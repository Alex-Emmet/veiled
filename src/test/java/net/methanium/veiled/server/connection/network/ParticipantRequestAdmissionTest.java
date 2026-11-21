package net.methanium.veiled.server.connection.network;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.UUID;
import java.util.stream.Collectors;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload;
import net.methanium.veiled.network.payload.gameplay.shop.PlaceShopOrderPayload;
import net.methanium.veiled.network.payload.setup.room.SetRoomReadyPayload;
import net.methanium.veiled.network.receiver.common.ParticipantRequestRoute;
import net.methanium.veiled.network.view.setup.room.ReadyToken;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.game.items.item.transaction.ItemRequestIds;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family;
import net.methanium.veiled.network.payload.inventory.FinishItemThrowPayload;
import net.methanium.veiled.network.payload.inventory.InventoryMenuKey;
import net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload;
import net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload.Outcome;
import net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload.Status;
import net.methanium.veiled.network.payload.inventory.InventoryOutcomePayload;
import net.methanium.veiled.network.payload.inventory.PopupActionPayload;
import net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime.Traffic;
import org.junit.jupiter.api.Test;

class ParticipantRequestAdmissionTest {
    @Test void routesDeclareDistinctPayloadsAndCorrelateTheOriginalOperation() {
        var routes = ParticipantRequestRoute.ROUTES;
        assertEquals(RequestDeferredPayload.Family.values().length, routes.size());
        assertEquals(Arrays.stream(RequestDeferredPayload.Family.values()).collect(Collectors.toSet()),
            routes.stream().map(ParticipantRequestRoute::family).collect(Collectors.toSet()));
        assertEquals(routes.size(), routes.stream().map(ParticipantRequestRoute::type).distinct().count());

        UUID id = UUID.randomUUID(), match = UUID.randomUUID();
        var purchase = new PlaceShopOrderPayload(match, id, "camera", 42);
        assertEquals(new RequestDeferredPayload.Context.Match(match), ParticipantRequestRoute.SHOP_PURCHASE.contextKey().apply(purchase));
        assertEquals(id, ParticipantRequestRoute.SHOP_PURCHASE.operationId().apply(purchase));

        var ready = new SetRoomReadyPayload(id, new ReadyToken(UUID.randomUUID(), 2, 3, 4, 5), true);
        assertEquals(new RequestDeferredPayload.Context.WaitingRoom(ready.token()), ParticipantRequestRoute.READY.contextKey().apply(ready));
        assertEquals(id, ParticipantRequestRoute.READY.operationId().apply(ready));

        var menu = new InventoryMenuKey(match, UUID.randomUUID(), 3);
        var action = new PopupActionPayload(UUID.randomUUID(), menu, UUID.randomUUID(), 2, id, PopupActionPayload.Action.SIGN_CONTRACT,
            null, null, -1);
        assertEquals(new RequestDeferredPayload.Context.Menu(menu), ParticipantRequestRoute.POPUP_ACTION.contextKey().apply(action));
        assertEquals(id, ParticipantRequestRoute.POPUP_ACTION.operationId().apply(action));
        var finish = new FinishItemThrowPayload(UUID.randomUUID(), id, match, 7, false);
        assertEquals(new RequestDeferredPayload.Context.Match(match), ParticipantRequestRoute.THROW_FINISH.contextKey().apply(finish));
        for (var route : routes) {
            var context = route.family() == RequestDeferredPayload.Family.READY ? new RequestDeferredPayload.Context.WaitingRoom(ready.token())
                : RequestDeferredPayload.MENU_FAMILIES.contains(route.family()) ? new RequestDeferredPayload.Context.Menu(menu)
                : new RequestDeferredPayload.Context.Match(match);
            assertTrue(RequestDeferredPayload.accepts(route.family(), context), route.family().name());
        }
    }

    @Test void inventoryFamiliesUseTheirDeclaredBudgets() {
        assertEquals(Traffic.READ, ParticipantRequestRoute.INVENTORY_OPEN.traffic());
        assertEquals(Traffic.CONTROL, ParticipantRequestRoute.INVENTORY_CANCEL.traffic());
        assertEquals(Traffic.PRIVATE, ParticipantRequestRoute.POPUP_OPEN.traffic());
        assertEquals(Traffic.READ, ParticipantRequestRoute.POPUP_PAGE.traffic());
        assertEquals(Traffic.CONTROL, ParticipantRequestRoute.POPUP_CLOSE.traffic());
        assertEquals(Traffic.PRIVATE, ParticipantRequestRoute.POPUP_ACTION.traffic());
        assertEquals(Traffic.PRIVATE, ParticipantRequestRoute.GROUND_INTERACTION.traffic());
        assertEquals(Traffic.PRIVATE, ParticipantRequestRoute.THROW_BEGIN.traffic());
        assertEquals(Traffic.PRIVATE, ParticipantRequestRoute.THROW_FINISH.traffic());
        assertEquals(Traffic.CONTROL, ParticipantRequestRoute.THROW_CANCEL.traffic());
        assertEquals(Traffic.CONTROL, ParticipantRequestRoute.INVENTORY_OUTCOME.traffic());
    }

    // Direct receivers would bypass receipts and budgets, so every inventory payload must be declared as a route.
    @Test void inventoryReceiversRegisterOnlyThroughDeclaredRoutes() throws Exception {
        var source = java.nio.file.Files.readString(java.nio.file.Path.of(System.getProperty("veiled.sourceRoot", "."),
            "src/java/net/methanium/veiled/network/receiver/inventory/InventoryNetworking.java"));
        assertFalse(source.contains("registerGlobalReceiver"));
        var declared = ParticipantRequestRoute.ROUTES.stream().map(route -> route.type().id().getPath()).collect(Collectors.toSet());
        var registered = java.util.regex.Pattern.compile("serverbound\\.register\\((\\w+)\\.TYPE").matcher(source).results()
            .map(match -> match.group(1)).toList();
        assertEquals(11, registered.size());
        for (String payload : registered) {
            var type = (net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type<?>) Class
                .forName("net.methanium.veiled.network.payload.inventory." + payload).getField("TYPE").get(null);
            assertTrue(declared.contains(type.id().getPath()), payload + " has no participant route");
        }
        assertEquals(11, java.util.regex.Pattern.compile("registerReplayable\\(|registerInventoryOutcome\\(").matcher(source).results().count());
    }

    @Test void cleanupReserveSurvivesAFullMutationLedger() {
        var ledger = new InventoryReceiptLedger(() -> NOW);
        for (int i = 0; i < InventoryReceiptLedger.ORDINARY_CAPACITY; i++) {
            assertNotNull(ledger.reserve(timed(), Family.POPUP_ACTION, MENU, "f" + i, false));
        }
        assertNull(ledger.reserve(timed(), Family.POPUP_ACTION, MENU, "full", false));
        assertNotNull(ledger.reserve(timed(), Family.POPUP_CLOSE, MENU, "close", true));
    }

    @Test void mutationIngressExhaustionLeavesCloseWorking() {
        var ledger = new InventoryReceiptLedger(() -> NOW);
        var wire = budget(Traffic.MUTATION_WIRE);
        var control = budget(Traffic.CONTROL);
        while (wire.spend(TICK)) { }
        var action = new Recorder();
        InventoryRequestAdmission.submit(ledger, wire, budget(Traffic.PRIVATE), TICK, Family.POPUP_ACTION, MENU, timed(), () -> "a", action.steps());
        assertEquals(1, action.deferrals);
        assertEquals(0, action.captures);
        assertEquals(0, ledger.size(), "Denied wire ingress must not allocate a receipt or arrival state");

        var close = new Recorder();
        InventoryRequestAdmission.submit(ledger, control, null, TICK, Family.POPUP_CLOSE, MENU, timed(), () -> "c", close.steps());
        assertEquals(1, close.executions);
        assertEquals(Status.COMPLETED, close.published.getFirst().status());
    }

    @Test void deferredOpenLaterSucceedsOnceAndTerminalReplayNeedsNoFreshCredit() {
        var ledger = new InventoryReceiptLedger(() -> NOW);
        var wire = budget(Traffic.MUTATION_WIRE);
        var read = budget(Traffic.READ);
        while (read.spend(TICK)) { }
        UUID open = timed();
        var steps = new Recorder();
        InventoryRequestAdmission.submit(ledger, wire, read, TICK, Family.INVENTORY_OPEN, MATCH, open, () -> "open", steps.steps());
        assertEquals(1, steps.deferrals);
        assertEquals(0, steps.executions);

        InventoryRequestAdmission.submit(ledger, wire, read, TICK + 1, Family.INVENTORY_OPEN, MATCH, open, () -> "open", steps.steps());
        assertEquals(1, steps.executions);
        assertEquals(1, steps.captures, "A deferred command keeps its first arrival and is not captured again");
        while (read.spend(TICK + 1)) { }

        InventoryRequestAdmission.submit(ledger, wire, read, TICK + 1, Family.INVENTORY_OPEN, MATCH, open, () -> "open", steps.steps());
        assertEquals(1, steps.executions);
        assertEquals(List.of(false, true), steps.replays);
        assertEquals(Status.COMPLETED, steps.published.getLast().status());

        InventoryRequestAdmission.submit(ledger, wire, read, TICK + 1, Family.INVENTORY_OPEN, MATCH, open, () -> "changed", steps.steps());
        assertEquals(Status.REJECTED, steps.sent.getLast().status(), "Changed arguments under one ID are conflicting reuse");
        assertEquals(1, steps.executions);
    }

    @Test void privateDeferralRetainsTheFirstFinishArrival() {
        var ledger = new InventoryReceiptLedger(() -> NOW);
        var wire = budget(Traffic.MUTATION_WIRE);
        var work = budget(Traffic.PRIVATE);
        while (work.spend(TICK)) { }
        long[] receipt = {-1};
        long[] clock = {TICK};
        var steps = new Recorder() {
            @Override boolean capture() {
                super.capture();
                if (receipt[0] < 0) receipt[0] = clock[0];
                return true;
            }

            @Override Outcome execute() {
                super.execute();
                return receipt[0] == TICK ? Outcome.COMPLETED : Outcome.rejected("moved");
            }
        };
        UUID finish = timed();
        InventoryRequestAdmission.submit(ledger, wire, work, TICK, Family.THROW_FINISH, MATCH, finish, () -> "finish", steps.steps());
        clock[0] = TICK + 5;
        InventoryRequestAdmission.submit(ledger, wire, work, TICK + 5, Family.THROW_FINISH, MATCH, finish, () -> "finish", steps.steps());
        assertEquals(TICK, receipt[0]);
        assertEquals(1, steps.captures);
        assertEquals(Status.COMPLETED, steps.published.getLast().status());
    }

    @Test void publicationFailureIsRepairedWithoutRepeatingTheCommand() {
        var wire = budget(Traffic.MUTATION_WIRE);
        var work = budget(Traffic.PRIVATE);
        var ledger = new InventoryReceiptLedger(() -> NOW);
        boolean[] fail = {true};
        var steps = new Recorder() {
            @Override void publish(InventoryOperationResultPayload result, boolean replay) {
                super.publish(result, replay);
                if (fail[0]) {
                    fail[0] = false;
                    throw new IllegalStateException("representation unavailable");
                }
            }
        };
        UUID action = timed();
        InventoryRequestAdmission.submit(ledger, wire, work, TICK, Family.POPUP_ACTION, MENU, action, () -> "seal", steps.steps());
        InventoryRequestAdmission.submit(ledger, wire, work, TICK, Family.POPUP_ACTION, MENU, action, () -> "seal", steps.steps());
        assertEquals(1, steps.executions);
        assertEquals(List.of(false, true), steps.replays);
    }

    @Test void outcomeQueriesNeverExecuteAndExpiredIdsNeverBecomeFresh() {
        long[] now = {NOW};
        var ledger = new InventoryReceiptLedger(() -> now[0]);
        var wire = budget(Traffic.MUTATION_WIRE);
        var work = budget(Traffic.PRIVATE);
        var control = budget(Traffic.CONTROL);
        UUID unknown = timed();
        var steps = new Recorder();
        InventoryRequestAdmission.query(ledger, control, TICK,
            new InventoryOutcomePayload(UUID.randomUUID(), Family.POPUP_ACTION, MENU, unknown, false), steps::deferred, steps::send);
        assertEquals(Status.UNKNOWN, steps.sent.getLast().status());
        assertEquals(0, ledger.size());

        InventoryRequestAdmission.query(ledger, control, TICK,
            new InventoryOutcomePayload(UUID.randomUUID(), Family.THROW_BEGIN, MATCH, unknown, true), steps::deferred, steps::send);
        assertEquals(Status.ABANDONED, steps.sent.getLast().status());
        InventoryRequestAdmission.submit(ledger, wire, work, TICK, Family.THROW_BEGIN, MATCH, unknown, () -> "begin", steps.steps());
        assertEquals(0, steps.executions, "An abandoned ID must never start after release");
        assertEquals(Status.ABANDONED, steps.published.getLast().status());

        UUID completed = timed();
        InventoryRequestAdmission.submit(ledger, wire, work, TICK, Family.GROUND_INTERACTION, MATCH, completed, () -> "g", steps.steps());
        assertEquals(1, steps.executions);
        now[0] = NOW + 10 * 60_000;
        assertEquals(0, ledger.size(), "Expired receipts are removed");
        InventoryRequestAdmission.submit(ledger, wire, work, TICK + 1, Family.GROUND_INTERACTION, MATCH, completed, () -> "g", steps.steps());
        assertEquals(1, steps.executions);
        assertEquals(Status.REJECTED, steps.sent.getLast().status());
    }

    private static final long NOW = 1_000_000_000L;
    private static final long TICK = 40;
    private static final UUID MATCH_ID = UUID.randomUUID();
    private static final RequestDeferredPayload.Context MATCH = new RequestDeferredPayload.Context.Match(MATCH_ID);
    private static final RequestDeferredPayload.Context MENU = new RequestDeferredPayload.Context.Menu(
        new InventoryMenuKey(MATCH_ID, UUID.randomUUID(), 4));

    private static UUID timed() {
        return ItemRequestIds.createAt(NOW);
    }

    private static ParticipantIngressBudget budget(Traffic traffic) {
        return new ParticipantIngressBudget(traffic.capacity, traffic.refill, TICK);
    }

    private static class Recorder {
        int deferrals;
        int captures;
        int executions;
        final List<InventoryOperationResultPayload> sent = new ArrayList<>();
        final List<InventoryOperationResultPayload> published = new ArrayList<>();
        final List<Boolean> replays = new ArrayList<>();

        void deferred(int retryAfterTicks) { deferrals++; }

        void send(InventoryOperationResultPayload result) { sent.add(result); }

        void publish(InventoryOperationResultPayload result, boolean replay) {
            published.add(result);
            replays.add(replay);
        }

        boolean capture() {
            captures++;
            return true;
        }

        Outcome execute() {
            executions++;
            return Outcome.COMPLETED;
        }

        InventoryRequestAdmission.Steps steps() {
            return new InventoryRequestAdmission.Steps(this::deferred, this::send, this::publish, this::capture, this::execute);
        }
    }

    @Test void exhaustingReadsLeavesCancellationCreditsAndRefillsNextTick() {
        var read = ParticipantRequestRoute.DOCUMENT_READ.traffic();
        var control = ParticipantRequestRoute.EXPOSURE_CANCEL.traffic();
        assertNotEquals(read, control);
        var reads = new ParticipantIngressBudget(read.capacity, read.refill, 4);
        var cancellations = new ParticipantIngressBudget(control.capacity, control.refill, 4);
        for (int i = 0; i < read.capacity; i++) assertTrue(reads.spend(4));
        assertFalse(reads.spend(4));
        assertEquals(1, reads.retryAfterTicks(4));
        assertTrue(cancellations.spend(4));
        assertTrue(reads.spend(5));
    }
}
