package net.methanium.veiled.network.payload.setup.snapshot;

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


import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.setup.MatchSetupViewCodec;
import net.methanium.veiled.network.codec.setup.RosterSetupViewCodec;
import net.methanium.veiled.network.codec.setup.GameSettingsViewCodec;
import net.methanium.veiled.network.view.setup.room.MatchSetupView;
import net.methanium.veiled.network.view.setup.roster.RosterSetupView;
import net.methanium.veiled.network.view.setup.settings.GameSettingsView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SetupSnapshotPayload(UUID roomEpoch, long configRevision, long editorContextRevision, long rosterRevision,
        UUID requestId, long revision, MatchSetupView matchSetup,
        RosterSetupView rosterSetup, GameSettingsView gameSettings,
        java.util.List<net.methanium.veiled.network.view.setup.settings.MatchPresetOptionView> matchPresets,
        boolean matchPresetLoadFailed) implements CustomPacketPayload {
    public SetupSnapshotPayload {
        java.util.Objects.requireNonNull(roomEpoch);
        java.util.Objects.requireNonNull(requestId);
        if (revision < 0 || configRevision < 0 || editorContextRevision < 0 || rosterRevision < 0)
            throw new IllegalArgumentException("Negative setup revision");
        matchPresets = java.util.List.copyOf(matchPresets);
    }
    public static final UUID PUSH = new UUID(0L, 0L);
    public static final Type<SetupSnapshotPayload> TYPE = new Type<>(Veiled.id("setup_snapshot_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SetupSnapshotPayload> CODEC = StreamCodec.of(
        (buf, payload) -> {
            buf.writeUUID(payload.roomEpoch()); buf.writeVarLong(payload.configRevision());
            buf.writeVarLong(payload.editorContextRevision()); buf.writeVarLong(payload.rosterRevision());
            buf.writeUUID(payload.requestId());
            buf.writeVarLong(payload.revision());
            MatchSetupViewCodec.CODEC.encode(buf, payload.matchSetup());
            RosterSetupViewCodec.CODEC.encode(buf, payload.rosterSetup());
            buf.writeBoolean(payload.gameSettings() != null);
            if (payload.gameSettings() != null) GameSettingsViewCodec.CODEC.encode(buf, payload.gameSettings());
            buf.writeVarInt(payload.matchPresets().size());
            for (var preset : payload.matchPresets()) {
                buf.writeUtf(preset.id());
                buf.writeUtf(preset.rosterPresetId());
                buf.writeBoolean(preset.mapId() != null);
                if (preset.mapId() != null) buf.writeUtf(preset.mapId());
                buf.writeBoolean(preset.supportsCurrentPlayerCount());
                buf.writeBoolean(preset.applicable());
                buf.writeUtf(preset.errorKey());
                buf.writeVarInt(preset.changes().size());
                for (var change : preset.changes()) {
                    buf.writeUtf(change.settingId());
                    buf.writeUtf(change.currentValue());
                    buf.writeUtf(change.proposedValue());
                }
            }
            buf.writeBoolean(payload.matchPresetLoadFailed());
        },
        buf -> {
            UUID epoch = buf.readUUID(); long configRevision = buf.readVarLong();
            long editorRevision = buf.readVarLong(), rosterRevision = buf.readVarLong();
            if (configRevision < 0 || editorRevision < 0 || rosterRevision < 0) throw new IllegalArgumentException("Negative setup revision");
            UUID request = buf.readUUID();
            long revision = buf.readVarLong();
            var match = MatchSetupViewCodec.CODEC.decode(buf);
            var roster = RosterSetupViewCodec.CODEC.decode(buf);
            var settings = buf.readBoolean() ? GameSettingsViewCodec.CODEC.decode(buf) : null;
            int count = buf.readVarInt();
            if (count < 0 || count > 4096) throw new IllegalArgumentException("Invalid match preset count");
            var presets = new java.util.ArrayList<net.methanium.veiled.network.view.setup.settings.MatchPresetOptionView>(count);
            for (int i = 0; i < count; i++) {
                String id = buf.readUtf();
                String rosterId = buf.readUtf();
                String map = buf.readBoolean() ? buf.readUtf() : null;
                boolean supports = buf.readBoolean();
                boolean applicable = buf.readBoolean();
                String errorKey = buf.readUtf();
                int changeCount = buf.readVarInt();
                if (changeCount < 0 || changeCount > 256)
                    throw new IllegalArgumentException("Invalid match preset setting difference count");
                var changes = new java.util.ArrayList<net.methanium.veiled.network.view.setup.settings.MatchPresetSettingDifferenceView>(changeCount);
                for (int j = 0; j < changeCount; j++) changes.add(
                    new net.methanium.veiled.network.view.setup.settings.MatchPresetSettingDifferenceView(
                        buf.readUtf(), buf.readUtf(), buf.readUtf()));
                presets.add(new net.methanium.veiled.network.view.setup.settings.MatchPresetOptionView(
                    id, rosterId, map, supports, applicable, errorKey, changes));
            }
            boolean presetLoadFailed = buf.readBoolean();
            return new SetupSnapshotPayload(epoch, configRevision, editorRevision, rosterRevision, request, revision, match, roster, settings, presets, presetLoadFailed);
        });

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
