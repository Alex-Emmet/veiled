package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Context;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family;
import net.methanium.veiled.network.payload.inventory.InventoryMenuKey;
import net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload;
import net.methanium.veiled.network.payload.inventory.InventoryOutcomePayload;
import net.methanium.veiled.network.payload.inventory.PopupActionPayload;
import net.methanium.veiled.network.payload.inventory.PopupStatePayload;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

class PopupStatePayloadTest {
    private static final InventoryMenuKey MENU = new InventoryMenuKey(UUID.randomUUID(), UUID.randomUUID(), 7);

    private static RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    }

    private static PopupStatePayload roundTrip(PopupStatePayload payload) {
        var buf = buffer();
        PopupStatePayload.CODEC.encode(buf, payload);
        var decoded = PopupStatePayload.CODEC.decode(buf);
        assertEquals(0, buf.readableBytes());
        return decoded;
    }

    @Test void openStorageAndActionPagesRoundTrip() {
        var folder = new PopupStatePayload(MENU, true, UUID.randomUUID(), UUID.randomUUID(), 3, 4, 5,
            List.of(24, 25, 26, 27, 28, 29), 9);
        assertEquals(folder, roundTrip(folder));
        var action = new PopupStatePayload(MENU, true, UUID.randomUUID(), UUID.randomUUID(), 0, 0, 1, List.of(), 10);
        assertEquals(action, roundTrip(action));
    }

    @Test void closedPayloadCarriesNoPageSlots() {
        var closed = PopupStatePayload.closed(MENU, 11);
        assertEquals(closed, roundTrip(closed));
        assertEquals(1, closed.pageCount());
        assertTrue(closed.containerSlots().isEmpty());
        assertThrows(IllegalArgumentException.class,
            () -> new PopupStatePayload(MENU, false, null, null, -1, 0, 2, List.of(), 11));
        assertThrows(IllegalArgumentException.class,
            () -> new PopupStatePayload(MENU, false, null, null, -1, 0, 1, List.of(0), 11));
    }

    @Test void impossiblePageCombinationsAreRejected() {
        UUID id = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> new PopupStatePayload(MENU, true, id, id, 0, 5, 5, List.of(0), 1));
        assertThrows(IllegalArgumentException.class, () -> new PopupStatePayload(MENU, true, id, id, 0, 0, 0, List.of(0), 1));
        assertThrows(IllegalArgumentException.class, () -> new PopupStatePayload(MENU, true, id, id, 0, 0, 1, List.of(-1), 1));
        assertThrows(IllegalArgumentException.class, () -> new PopupStatePayload(MENU, true, id, id, 0, 0, 1, List.of(2, 2), 1));
        assertThrows(IllegalArgumentException.class, () -> new PopupStatePayload(MENU, true, null, id, 0, 0, 1, List.of(), 1));
    }

    @Test void oversizedSlotListsAreRejectedBeforeAllocation() {
        UUID id = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> new PopupStatePayload(MENU, true, id, id, 0, 0, 1,
            List.of(0, 1, 2, 3, 4, 5, 6), 1));
        var buf = buffer();
        InventoryMenuKey.STREAM_CODEC.encode(buf, MENU);
        buf.writeBoolean(true);
        buf.writeUUID(id);
        buf.writeUUID(id);
        buf.writeVarInt(0);
        buf.writeVarInt(0);
        buf.writeVarInt(1);
        buf.writeVarInt(Integer.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, () -> PopupStatePayload.CODEC.decode(buf));
    }

    @Test void theChangedLayoutUsesANewPayloadIdentity() {
        assertEquals("veiled:popup_state_v3", PopupStatePayload.TYPE.id().toString());
    }

    @Test void menuKeysRejectMalformedIdentity() {
        assertThrows(NullPointerException.class, () -> new InventoryMenuKey(null, UUID.randomUUID(), 1));
        assertThrows(NullPointerException.class, () -> new InventoryMenuKey(UUID.randomUUID(), null, 1));
        assertThrows(IllegalArgumentException.class, () -> new InventoryMenuKey(UUID.randomUUID(), UUID.randomUUID(), -1));
        var buf = buffer();
        buf.writeUUID(UUID.randomUUID());
        buf.writeUUID(UUID.randomUUID());
        buf.writeVarInt(-3);
        assertThrows(IllegalArgumentException.class, () -> InventoryMenuKey.STREAM_CODEC.decode(buf));
    }

    @Test void menuContextsCorrelateOnlyMenuFamilies() {
        UUID operation = UUID.randomUUID();
        var menu = new Context.Menu(MENU);
        var deferred = new RequestDeferredPayload(Family.POPUP_ACTION, menu, operation, 3);
        var buf = buffer();
        RequestDeferredPayload.CODEC.encode(buf, deferred);
        assertEquals(deferred, RequestDeferredPayload.CODEC.decode(buf));
        assertEquals(0, buf.readableBytes());

        assertThrows(IllegalArgumentException.class, () -> new RequestDeferredPayload(Family.READY, menu, operation, 3));
        assertThrows(IllegalArgumentException.class, () -> new RequestDeferredPayload(Family.SHOP_PURCHASE, menu, operation, 3));
        assertThrows(IllegalArgumentException.class,
            () -> new RequestDeferredPayload(Family.POPUP_OPEN, new Context.Match(MENU.matchId()), operation, 3));
        assertThrows(IllegalArgumentException.class,
            () -> new RequestDeferredPayload(Family.INVENTORY_OPEN, menu, operation, 3));
        assertTrue(RequestDeferredPayload.accepts(Family.INVENTORY_OUTCOME, menu));
        assertTrue(RequestDeferredPayload.accepts(Family.THROW_FINISH, new Context.Match(MENU.matchId())));

        var bad = buffer();
        bad.writeEnum(Family.POPUP_PAGE);
        bad.writeByte(9);
        assertThrows(IllegalArgumentException.class, () -> RequestDeferredPayload.CODEC.decode(bad));
    }

    @Test void operationResultsAndRequestsRoundTripTheirCorrelation() {
        UUID operation = UUID.randomUUID();
        var result = new InventoryOperationResultPayload(Family.POPUP_ACTION, new Context.Menu(MENU), operation,
            InventoryOperationResultPayload.Status.REJECTED, "error.veiled.item.invalid_phase");
        var buf = buffer();
        InventoryOperationResultPayload.CODEC.encode(buf, result);
        assertEquals(result, InventoryOperationResultPayload.CODEC.decode(buf));
        assertThrows(IllegalArgumentException.class, () -> new InventoryOperationResultPayload(Family.POPUP_OPEN,
            new Context.Match(MENU.matchId()), operation, InventoryOperationResultPayload.Status.COMPLETED, null));

        var action = new PopupActionPayload(UUID.randomUUID(), MENU, UUID.randomUUID(), 4, operation,
            PopupActionPayload.Action.INSPECT_ITEM, null, UUID.randomUUID(), 9);
        var actionBuf = buffer();
        PopupActionPayload.CODEC.encode(actionBuf, action);
        assertEquals(action, PopupActionPayload.CODEC.decode(actionBuf));
        assertEquals(PopupActionPayload.Action.SIGN_CONTRACT, PopupActionPayload.Action.fromId("sign_contract"));
        assertNull(PopupActionPayload.Action.fromId("toggle"));
        assertThrows(IllegalArgumentException.class, () -> new PopupActionPayload(UUID.randomUUID(), MENU, UUID.randomUUID(), 4,
            operation, PopupActionPayload.Action.INSPECT_ITEM, null, UUID.randomUUID(), -1));

        var query = new InventoryOutcomePayload(UUID.randomUUID(), Family.THROW_BEGIN, new Context.Match(MENU.matchId()), operation, true);
        var queryBuf = buffer();
        InventoryOutcomePayload.CODEC.encode(queryBuf, query);
        assertEquals(query, InventoryOutcomePayload.CODEC.decode(queryBuf));
        assertThrows(IllegalArgumentException.class, () -> new InventoryOutcomePayload(UUID.randomUUID(), Family.INVENTORY_OUTCOME,
            new Context.Match(MENU.matchId()), operation, false));
    }
}
