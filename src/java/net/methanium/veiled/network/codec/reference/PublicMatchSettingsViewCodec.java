package net.methanium.veiled.network.codec.reference;

import java.util.ArrayList;
import net.methanium.veiled.network.view.reference.PublicMatchSettingsView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public final class PublicMatchSettingsViewCodec {
    private PublicMatchSettingsViewCodec() {}
    public static final StreamCodec<RegistryFriendlyByteBuf, PublicMatchSettingsView> CODEC = StreamCodec.of(
        (buf, view) -> {
            buf.writeUUID(view.matchId());
            buf.writeVarInt(view.entries().size());
            for (var entry : view.entries()) {
                buf.writeUtf(entry.settingId());
                buf.writeUtf(entry.effectiveValue());
                buf.writeUtf(entry.value());
                buf.writeUtf(entry.mapValue());
            }
        }, buf -> {
            var matchId = buf.readUUID();
            int count = buf.readVarInt();
            if (count < 0 || count > 256) throw new IllegalArgumentException("Invalid public setting count");
            var entries = new ArrayList<PublicMatchSettingsView.Entry>(count);
            for (int i = 0; i < count; i++) entries.add(new PublicMatchSettingsView.Entry(buf.readUtf(), buf.readUtf(), buf.readUtf(), buf.readUtf()));
            return new PublicMatchSettingsView(matchId, entries);
        });
}
