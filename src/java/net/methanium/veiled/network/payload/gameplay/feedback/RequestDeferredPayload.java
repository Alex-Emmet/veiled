package net.methanium.veiled.network.payload.gameplay.feedback;

import java.util.EnumSet;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.payload.inventory.InventoryMenuKey;
import net.methanium.veiled.network.view.setup.room.ReadyToken;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RequestDeferredPayload(Family family, Context context, UUID operationId, int retryAfterTicks) implements CustomPacketPayload {
    public enum Family {
        DOCUMENT_READ, DOCUMENT_EDIT, DOCUMENT_TEAR, SHOP_READ, SHOP_PURCHASE, SHOP_CANCEL, READY,
        CAMERA_CAPTURE, PHOTO_UPLOAD, PHOTO_STATUS, EXPOSURE_CANCEL, CAPTURE_CANCEL,
        INVENTORY_OPEN, INVENTORY_CANCEL, POPUP_OPEN, POPUP_PAGE, POPUP_CLOSE, POPUP_ACTION,
        GROUND_INTERACTION, THROW_BEGIN, THROW_FINISH, THROW_CANCEL, INVENTORY_OUTCOME, OBSERVER_INVENTORY_OPEN
    }

    public sealed interface Context {
        record Match(UUID id) implements Context {}
        record WaitingRoom(ReadyToken token) implements Context {}
        record Menu(InventoryMenuKey key) implements Context {}
    }

    public static final EnumSet<Family> MENU_FAMILIES = EnumSet.of(
        Family.INVENTORY_CANCEL, Family.POPUP_OPEN, Family.POPUP_PAGE, Family.POPUP_CLOSE, Family.POPUP_ACTION);
    public static final int MAX_RETRY_TICKS = 200;
    public static final Type<RequestDeferredPayload> TYPE = new Type<>(Veiled.id("participant_request_deferred"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RequestDeferredPayload> CODEC = StreamCodec.of(
        (buf, payload) -> {
            buf.writeEnum(payload.family());
            writeContext(buf, payload.context());
            buf.writeUUID(payload.operationId());
            buf.writeVarInt(payload.retryAfterTicks());
        },
        buf -> new RequestDeferredPayload(buf.readEnum(Family.class), readContext(buf), buf.readUUID(), buf.readVarInt()));

    public RequestDeferredPayload {
        java.util.Objects.requireNonNull(operationId);
        if (!accepts(family, context) || retryAfterTicks < 1 || retryAfterTicks > MAX_RETRY_TICKS) {
            throw new IllegalArgumentException("Invalid participant request deferral");
        }
    }

    // Readiness stays bound to the waiting room, and only menu operations name a menu lifetime.
    public static boolean accepts(Family family, Context context) {
        if (family == null || context == null) return false;
        if (family == Family.INVENTORY_OUTCOME) return context instanceof Context.Match || context instanceof Context.Menu;
        return switch (context) {
            case Context.WaitingRoom ignored -> family == Family.READY;
            case Context.Menu ignored -> MENU_FAMILIES.contains(family);
            case Context.Match ignored -> family != Family.READY && !MENU_FAMILIES.contains(family);
        };
    }

    public static void writeContext(RegistryFriendlyByteBuf buf, Context context) {
        switch (context) {
            case Context.Match match -> {
                buf.writeByte(0);
                buf.writeUUID(match.id());
            }
            case Context.WaitingRoom waiting -> {
                buf.writeByte(1);
                var token = waiting.token();
                buf.writeUUID(token.roomEpoch());
                buf.writeVarLong(token.waitingCycle());
                buf.writeVarLong(token.selectionRevision());
                buf.writeVarLong(token.publicRulesRevision());
                buf.writeVarLong(token.rosterRevision());
            }
            case Context.Menu menu -> {
                buf.writeByte(2);
                InventoryMenuKey.STREAM_CODEC.encode(buf, menu.key());
            }
        }
    }

    public static Context readContext(RegistryFriendlyByteBuf buf) {
        return switch (buf.readUnsignedByte()) {
            case 0 -> new Context.Match(buf.readUUID());
            case 1 -> new Context.WaitingRoom(new ReadyToken(buf.readUUID(), buf.readVarLong(), buf.readVarLong(),
                buf.readVarLong(), buf.readVarLong()));
            case 2 -> new Context.Menu(InventoryMenuKey.STREAM_CODEC.decode(buf));
            default -> throw new IllegalArgumentException("Invalid participant request context");
        };
    }

    @Override public Type<RequestDeferredPayload> type() { return TYPE; }
}
