package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record PopupActionPayload(UUID nonce, InventoryMenuKey menu, UUID popupSessionId, long generation, UUID requestId,
        Action action, UUID targetPlayer, UUID targetItemId, long expectedTargetRevision) implements CustomPacketPayload {
    public enum Action {
        MAKE_LETTER, MAKE_CONTRACT, MAKE_WILL, SEND_LETTER, SIGN_CONTRACT, REGISTER_WILL, OPEN_NOTEBOOK, READ_DOCUMENT, INSPECT_ITEM;

        public static Action fromId(String actionId) {
            for (Action action : values()) {
                if (action.name().equalsIgnoreCase(actionId)) return action;
            }
            return null;
        }
    }

    public static final Type<PopupActionPayload> TYPE = new Type<>(Veiled.id("popup_action_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PopupActionPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeUUID(value.nonce());
            InventoryMenuKey.STREAM_CODEC.encode(buf, value.menu());
            buf.writeUUID(value.popupSessionId());
            buf.writeVarLong(value.generation());
            buf.writeUUID(value.requestId());
            buf.writeEnum(value.action());
            buf.writeBoolean(value.targetPlayer() != null);
            if (value.targetPlayer() != null) buf.writeUUID(value.targetPlayer());
            buf.writeBoolean(value.targetItemId() != null);
            if (value.targetItemId() != null) {
                buf.writeUUID(value.targetItemId());
                buf.writeVarLong(value.expectedTargetRevision());
            }
        },
        buf -> {
            UUID nonce = buf.readUUID();
            var menu = InventoryMenuKey.STREAM_CODEC.decode(buf);
            UUID popup = buf.readUUID();
            long generation = buf.readVarLong();
            UUID request = buf.readUUID();
            var action = buf.readEnum(Action.class);
            UUID player = buf.readBoolean() ? buf.readUUID() : null;
            UUID item = buf.readBoolean() ? buf.readUUID() : null;
            return new PopupActionPayload(nonce, menu, popup, generation, request, action, player, item,
                item == null ? -1 : buf.readVarLong());
        });

    public PopupActionPayload {
        if (nonce == null || menu == null || popupSessionId == null || generation < 0 || requestId == null || action == null
                || (targetItemId == null) != (expectedTargetRevision < 0)) {
            throw new IllegalArgumentException("Invalid popup action");
        }
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
