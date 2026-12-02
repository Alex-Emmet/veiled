package net.methanium.veiled.network.payload.inventory;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.items.item.popup.PopupPresentation;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

// Popup identity plus the accepted page mapping; item contents travel through menu synchronization.
public record PopupStatePayload(InventoryMenuKey menu, boolean open, UUID popupSessionId, UUID sourceItemId,
        int sourceMenuSlot, int page, int pageCount, List<Integer> containerSlots, long generation)
        implements CustomPacketPayload {
    // The menu identity changed the layout, so this ID replaces the earlier popup state payloads.
    public static final Type<PopupStatePayload> TYPE = new Type<>(Veiled.id("popup_state_v3"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PopupStatePayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            InventoryMenuKey.STREAM_CODEC.encode(buf, value.menu());
            buf.writeBoolean(value.open());
            if (value.open()) {
                buf.writeUUID(value.popupSessionId());
                buf.writeUUID(value.sourceItemId());
                buf.writeVarInt(value.sourceMenuSlot());
                buf.writeVarInt(value.page());
                buf.writeVarInt(value.pageCount());
                buf.writeVarInt(value.containerSlots().size());
                value.containerSlots().forEach(buf::writeVarInt);
            }
            buf.writeVarLong(value.generation());
        },
        buf -> {
            var menu = InventoryMenuKey.STREAM_CODEC.decode(buf);
            if (!buf.readBoolean()) return closed(menu, buf.readVarLong());
            UUID popupId = buf.readUUID();
            UUID sourceId = buf.readUUID();
            int sourceSlot = buf.readVarInt();
            int page = buf.readVarInt();
            int pageCount = buf.readVarInt();
            int slotCount = buf.readVarInt();
            if (slotCount < 0 || slotCount > PopupPresentation.STORAGE_PAGE_SIZE) {
                throw new IllegalArgumentException("Popup page slot count exceeds the visible page");
            }
            var slots = new ArrayList<Integer>(slotCount);
            for (int i = 0; i < slotCount; i++) slots.add(buf.readVarInt());
            return new PopupStatePayload(menu, true, popupId, sourceId, sourceSlot, page, pageCount, slots,
                buf.readVarLong());
        });

    public PopupStatePayload {
        containerSlots = List.copyOf(containerSlots);
        if (menu == null || pageCount < 1 || page < 0 || page >= pageCount
                || containerSlots.size() > PopupPresentation.STORAGE_PAGE_SIZE
                || containerSlots.stream().anyMatch(slot -> slot < 0)
                || containerSlots.stream().distinct().count() != containerSlots.size()
                || open == (popupSessionId == null) || open == (sourceItemId == null)
                || !open && (pageCount != 1 || !containerSlots.isEmpty())) {
            throw new IllegalArgumentException("Invalid popup state");
        }
    }

    public static PopupStatePayload closed(InventoryMenuKey menu, long generation) {
        return new PopupStatePayload(menu, false, null, null, -1, 0, 1, List.of(), generation);
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
