package net.methanium.veiled.network;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.network.view.GameSettingEntryView;
import net.methanium.veiled.network.view.GameSettingsView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public final class GameSettingsViewCodec {
    private GameSettingsViewCodec() {}
    public static final StreamCodec<RegistryFriendlyByteBuf, GameSettingsView> CODEC =
        StreamCodec.of(GameSettingsViewCodec::write, GameSettingsViewCodec::read);
    private static void write(RegistryFriendlyByteBuf buf, GameSettingsView view) {
        buf.writeLong(view.revision()); buf.writeUtf(view.mapId());
        buf.writeVarInt(view.settings().size());
        for (var entry : view.settings()) {
            buf.writeUtf(entry.id()); buf.writeUtf(entry.mapDefault());
            buf.writeBoolean(entry.overrideValue() != null);
            if (entry.overrideValue() != null) buf.writeUtf(entry.overrideValue());
            buf.writeUtf(entry.effectiveValue()); buf.writeUtf(entry.type()); buf.writeUtf(entry.inputValue());
            buf.writeUtf(entry.mapDefaultInputValue());
        }
        buf.writeVarInt(view.issueCodes().size()); view.issueCodes().forEach(buf::writeUtf);
    }
    private static GameSettingsView read(RegistryFriendlyByteBuf buf) {
        long revision = buf.readLong(); String mapId = buf.readUtf();
        int count = size(buf); List<GameSettingEntryView> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) entries.add(new GameSettingEntryView(buf.readUtf(), buf.readUtf(),
            buf.readBoolean() ? buf.readUtf() : null, buf.readUtf(), buf.readUtf(), buf.readUtf(), buf.readUtf()));
        int issueCount = size(buf); List<String> issueCodes = new ArrayList<>(issueCount);
        for (int i = 0; i < issueCount; i++) issueCodes.add(buf.readUtf());
        return new GameSettingsView(revision, mapId, entries, issueCodes);
    }
    private static int size(RegistryFriendlyByteBuf buf) {
        int size = buf.readVarInt(); if (size < 0 || size > 128) throw new IllegalArgumentException("Invalid settings list size"); return size;
    }
}
