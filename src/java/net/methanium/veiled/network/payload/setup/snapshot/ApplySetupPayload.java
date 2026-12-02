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


import java.util.*;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ApplySetupPayload(UUID roomEpoch, UUID operationId, long expectedConfigRevision,
        long expectedEditorContextRevision, long expectedRosterRevision, SetupPatch patch) implements CustomPacketPayload {
    public ApplySetupPayload {
        Objects.requireNonNull(roomEpoch); Objects.requireNonNull(operationId); Objects.requireNonNull(patch);
        if (expectedConfigRevision < 0 || expectedEditorContextRevision < 0 || expectedRosterRevision < 0)
            throw new IllegalArgumentException("Negative setup revision");
    }
    public static final Type<ApplySetupPayload> TYPE = new Type<>(Veiled.id("apply_setup"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ApplySetupPayload> CODEC = StreamCodec.of(
        (buf, command) -> {
            buf.writeUUID(command.roomEpoch()); buf.writeUUID(command.operationId());
            buf.writeVarLong(command.expectedConfigRevision()); buf.writeVarLong(command.expectedEditorContextRevision());
            buf.writeVarLong(command.expectedRosterRevision());
            var p = command.patch();
            buf.writeBoolean(p.map() != null);
            if (p.map() != null) { buf.writeUtf(p.map().id(), 128); buf.writeBoolean(p.map().clearOverrides()); }
            writeString(buf, p.matchPresetId()); writeString(buf, p.rosterPresetId());
            buf.writeBoolean(p.counts() != null);
            if (p.counts() != null) {
                buf.writeVarInt(p.counts().villagers()); buf.writeVarInt(p.counts().burdeners());
                buf.writeVarInt(p.counts().accomplices()); buf.writeVarInt(p.counts().instigators()); buf.writeVarInt(p.counts().neutrals());
            }
            buf.writeByte(p.rolePool() == null ? 0 : switch (p.rolePool()) { case ENABLE_ALL -> 1; case DISABLE_ALL -> 2; });
            buf.writeVarInt(p.roles().size());
            for (var role : p.roles()) { buf.writeUtf(role.id(), 128); buf.writeBoolean(role.enabled()); }
            buf.writeBoolean(p.resetAllOverrides()); buf.writeVarInt(p.settings().size());
            for (var change : p.settings()) {
                buf.writeUtf(change.setting(), 128); buf.writeBoolean(change.clear());
                if (!change.clear()) buf.writeUtf(change.value(), 256);
            }
        }, buf -> {
            UUID epoch = buf.readUUID(), operation = buf.readUUID();
            long config = buf.readVarLong(), editor = buf.readVarLong(), roster = buf.readVarLong();
            var map = buf.readBoolean() ? new SetupPatch.MapSelection(buf.readUtf(128), buf.readBoolean()) : null;
            String matchPreset = readString(buf), rosterPreset = readString(buf);
            var counts = buf.readBoolean() ? new RosterCounts(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt()) : null;
            var pool = switch (buf.readUnsignedByte()) {
                case 0 -> null; case 1 -> RolePoolOperation.ENABLE_ALL; case 2 -> RolePoolOperation.DISABLE_ALL;
                default -> throw new IllegalArgumentException("Unknown role pool operation");
            };
            int roleCount = count(buf, 512); var roles = new ArrayList<SetupPatch.RoleChange>(roleCount);
            for (int i = 0; i < roleCount; i++) roles.add(new SetupPatch.RoleChange(buf.readUtf(128), buf.readBoolean()));
            boolean reset = buf.readBoolean(); int settingCount = count(buf, GameSettingCatalog.all().size());
            var settings = new ArrayList<ApplyGameSettingOverridesPayload.Change>(settingCount);
            for (int i = 0; i < settingCount; i++) {
                String id = buf.readUtf(128); boolean clear = buf.readBoolean();
                settings.add(new ApplyGameSettingOverridesPayload.Change(id, clear, clear ? "" : buf.readUtf(256)));
            }
            return new ApplySetupPayload(epoch, operation, config, editor, roster,
                new SetupPatch(map, matchPreset, rosterPreset, counts, pool, roles, reset, settings));
        });
    private static void writeString(RegistryFriendlyByteBuf buf, String s) { buf.writeBoolean(s != null); if (s != null) buf.writeUtf(s, 128); }
    private static String readString(RegistryFriendlyByteBuf buf) { return buf.readBoolean() ? buf.readUtf(128) : null; }
    private static int count(RegistryFriendlyByteBuf buf, int max) {
        int count = buf.readVarInt();
        if (count < 0 || count > max) throw new IllegalArgumentException("Invalid setup patch count");
        return count;
    }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
