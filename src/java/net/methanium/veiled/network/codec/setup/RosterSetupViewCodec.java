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

import net.methanium.veiled.network.view.setup.roster.RoleSetupEntryView;
import net.methanium.veiled.network.view.setup.roster.RoleSetupArchetypeView;
import net.methanium.veiled.network.view.setup.roster.RosterPresetOptionView;
import net.methanium.veiled.network.view.setup.roster.RoleSetupIssueView;
import net.methanium.veiled.network.view.setup.roster.RosterSetupView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public final class RosterSetupViewCodec {
    private RosterSetupViewCodec() {}

    public static final StreamCodec<RegistryFriendlyByteBuf, RosterSetupView> CODEC =
        StreamCodec.of(RosterSetupViewCodec::write, RosterSetupViewCodec::read);

    private static void write(RegistryFriendlyByteBuf buffer, RosterSetupView view) {
        buffer.writeVarLong(view.revision());
        buffer.writeBoolean(view.sourcePresetId() != null);
        if (view.sourcePresetId() != null) buffer.writeUtf(view.sourcePresetId());
        buffer.writeVarInt(view.playerCount());
        buffer.writeVarInt(view.presets().size());
        for (RosterPresetOptionView preset : view.presets()) {
            buffer.writeUtf(preset.id());
            buffer.writeBoolean(preset.supportsCurrentPlayerCount());
            buffer.writeVarInt(preset.supportedPlayerCounts().size());
            for (int count : preset.supportedPlayerCounts()) buffer.writeVarInt(count);
        }
        buffer.writeVarInt(view.archetypes().size());
        for (RoleSetupArchetypeView summary : view.archetypes()) {
            buffer.writeUtf(summary.archetype());
            buffer.writeVarInt(summary.configuredCount());
            buffer.writeVarInt(summary.enabledCandidates());
        }
        buffer.writeVarInt(view.roles().size());
        for (RoleSetupEntryView entry : view.roles()) {
            RolePublicViewCodec.write(buffer, entry.role());
            buffer.writeBoolean(entry.enabled());
            buffer.writeBoolean(entry.impossible());
            buffer.writeBoolean(entry.guaranteed());
        }
        buffer.writeVarInt(view.issues().size());
        for (RoleSetupIssueView issue : view.issues()) {
            buffer.writeEnum(issue.severity());
            buffer.writeUtf(issue.code());
            TranslationArgumentsCodec.write(buffer, issue.arguments());
            if (issue.affectedPublicRoleIds().size() > 256) throw new IllegalArgumentException("Too many issue subjects");
            buffer.writeVarInt(issue.affectedPublicRoleIds().size());
            issue.affectedPublicRoleIds().forEach(buffer::writeUtf);
        }
    }

    private static RosterSetupView read(RegistryFriendlyByteBuf buffer) {
        long revision = buffer.readVarLong();
        String presetId = buffer.readBoolean() ? buffer.readUtf() : null;
        int playerCount = buffer.readVarInt();
        int presetCount = readSize(buffer, "preset");
        List<RosterPresetOptionView> presets = new ArrayList<>(presetCount);
        for (int index = 0; index < presetCount; index++) {
            String id = buffer.readUtf();
            boolean supportsCurrentPlayerCount = buffer.readBoolean();
            int countSize = readSize(buffer, "supported player count");
            List<Integer> supportedPlayerCounts = new ArrayList<>(countSize);
            for (int count = 0; count < countSize; count++) supportedPlayerCounts.add(buffer.readVarInt());
            presets.add(new RosterPresetOptionView(id, supportsCurrentPlayerCount, supportedPlayerCounts));
        }
        int archetypeCount = readSize(buffer, "archetype");
        List<RoleSetupArchetypeView> archetypes = new ArrayList<>(archetypeCount);
        for (int index = 0; index < archetypeCount; index++) {
            archetypes.add(new RoleSetupArchetypeView(buffer.readUtf(), buffer.readVarInt(), buffer.readVarInt()));
        }
        int roleCount = readSize(buffer, "role");
        List<RoleSetupEntryView> roles = new ArrayList<>(roleCount);
        for (int index = 0; index < roleCount; index++) {
            roles.add(new RoleSetupEntryView(RolePublicViewCodec.read(buffer), buffer.readBoolean(),
                buffer.readBoolean(), buffer.readBoolean()));
        }
        int issueCount = readSize(buffer, "issue");
        List<RoleSetupIssueView> issues = new ArrayList<>(issueCount);
        for (int index = 0; index < issueCount; index++) {
            var severity = buffer.readEnum(net.methanium.veiled.network.view.setup.roster.RoleSetupIssueSeverity.class);
            var code = buffer.readUtf();
            var arguments = TranslationArgumentsCodec.read(buffer);
            int subjectCount = buffer.readVarInt();
            if (subjectCount < 0 || subjectCount > 256) throw new IllegalArgumentException("Invalid issue subject count: " + subjectCount);
            List<String> subjects = new ArrayList<>(subjectCount);
            for (int subject = 0; subject < subjectCount; subject++) subjects.add(buffer.readUtf());
            issues.add(new RoleSetupIssueView(severity, code, arguments, subjects));
        }
        return new RosterSetupView(revision, presetId, playerCount, presets, archetypes, roles, issues);
    }

    private static int readSize(RegistryFriendlyByteBuf buffer, String name) {
        int size = buffer.readVarInt();
        if (size < 0 || size > 4096) throw new IllegalArgumentException("Invalid role setup " + name + " size: " + size);
        return size;
    }
}
