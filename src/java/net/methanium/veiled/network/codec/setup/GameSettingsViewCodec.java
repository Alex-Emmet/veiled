package net.methanium.veiled.network.codec.setup;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.network.view.setup.settings.GameSettingEntryView;
import net.methanium.veiled.network.view.setup.settings.GameConfigIssueView;
import net.methanium.veiled.network.view.setup.settings.GameSettingsView;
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
        buf.writeVarInt(view.issues().size());
        for (var issue : view.issues()) {
            buf.writeUtf(issue.code()); buf.writeUtf(issue.settingId());
            buf.writeVarInt(issue.arguments().size());
            issue.arguments().forEach(buf::writeUtf);
        }
    }
    private static GameSettingsView read(RegistryFriendlyByteBuf buf) {
        long revision = buf.readLong(); String mapId = buf.readUtf();
        int count = size(buf); List<GameSettingEntryView> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) entries.add(new GameSettingEntryView(buf.readUtf(), buf.readUtf(),
            buf.readBoolean() ? buf.readUtf() : null, buf.readUtf(), buf.readUtf(), buf.readUtf(), buf.readUtf()));
        int issueCount = size(buf); List<GameConfigIssueView> issues = new ArrayList<>(issueCount);
        for (int i = 0; i < issueCount; i++) {
            String code = buf.readUtf(); String settingId = buf.readUtf();
            int argumentCount = size(buf); List<String> arguments = new ArrayList<>(argumentCount);
            for (int j = 0; j < argumentCount; j++) arguments.add(buf.readUtf());
            issues.add(new GameConfigIssueView(code, settingId, arguments));
        }
        return new GameSettingsView(revision, mapId, entries, issues);
    }
    private static int size(RegistryFriendlyByteBuf buf) {
        int size = buf.readVarInt(); if (size < 0 || size > 128) throw new IllegalArgumentException("Invalid settings list size"); return size;
    }
}
