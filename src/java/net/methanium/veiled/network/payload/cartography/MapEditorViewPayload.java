package net.methanium.veiled.network.payload.cartography;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.cartography.MapEditorViewCodec;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record MapEditorViewPayload(MapEditorView view) implements CustomPacketPayload {
    public static final Type<MapEditorViewPayload> TYPE = new Type<>(Veiled.id("map_editor_view_v4"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MapEditorViewPayload> CODEC =
        StreamCodec.composite(MapEditorViewCodec.CODEC, MapEditorViewPayload::view, MapEditorViewPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
