package net.methanium.veiled.network.codec.setup;

import net.methanium.veiled.connection.JoinState;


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
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public final class MatchSetupViewCodec {
    private MatchSetupViewCodec() {}
    public static final StreamCodec<RegistryFriendlyByteBuf, MatchSetupView> CODEC =
        StreamCodec.of(MatchSetupViewCodec::write, MatchSetupViewCodec::read);

    private static void write(RegistryFriendlyByteBuf buf, MatchSetupView view) {
        buf.writeLong(view.revision());
        var roster = view.roster();
        buf.writeNullable(roster.sourcePresetId(), (buffer, value) -> buffer.writeUtf(value));
        buf.writeVarInt(roster.playerCount()); buf.writeVarInt(roster.villagers());
        buf.writeVarInt(roster.burdeners()); buf.writeVarInt(roster.accomplices());
        buf.writeVarInt(roster.instigators()); buf.writeVarInt(roster.neutrals()); buf.writeVarInt(roster.possibleRoleCount());
        buf.writeBoolean(roster.valid());
        buf.writeNullable(view.selectedMapId(), (buffer, value) -> buffer.writeUtf(value));
        buf.writeVarInt(view.overrideCount()); buf.writeVarInt(view.timingOverrideCount());
        buf.writeVarInt(view.ruleOverrideCount()); buf.writeVarInt(view.advancedOverrideCount());
        buf.writeVarInt(view.roleOverrideCount());
        buf.writeVarInt(RoomProtocolLimits.requireSetupCollectionSize(view.participants().size()));
        for (var player : view.participants()) {
            buf.writeUUID(player.playerId()); buf.writeUtf(player.name()); buf.writeEnum(player.state());
            buf.writeBoolean(player.online()); buf.writeBoolean(player.included());
        }
        buf.writeVarInt(view.maps().size());
        for (var map : view.maps()) {
            buf.writeUtf(map.id()); buf.writeUtf(map.displayName());
            buf.writeVarInt(map.playerSlots()); buf.writeVarInt(map.executionPositions());
            buf.writeBoolean(map.compatible()); writeIssues(buf, map.issues());
        }
        writeIssues(buf, view.issues());
        buf.writeEnum(view.locatorBarMode());
        buf.writeEnum(view.defaultLocatorBarMode());
        buf.writeBoolean(view.locatorBarOverridden());
    }

    private static MatchSetupView read(RegistryFriendlyByteBuf buf) {
        long revision = buf.readLong();
        var roster = new MatchSetupRosterView(buf.readNullable(buffer -> buffer.readUtf()),
            buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
            buf.readVarInt(), buf.readVarInt(), buf.readBoolean());
        String selected = buf.readNullable(buffer -> buffer.readUtf());
        int total = buf.readVarInt(), timing = buf.readVarInt(), rules = buf.readVarInt(), advanced = buf.readVarInt();
        int role = buf.readVarInt();
        int participantCount = RoomProtocolLimits.requireSetupCollectionSize(buf.readVarInt());
        List<LobbyParticipantView> participants = new ArrayList<>(participantCount);
        for (int i = 0; i < participantCount; i++) participants.add(new LobbyParticipantView(buf.readUUID(), buf.readUtf(),
            buf.readEnum(net.methanium.veiled.connection.JoinState.class), buf.readBoolean(), buf.readBoolean()));
        int count = size(buf);
        List<MatchSetupMapView> maps = new ArrayList<>(count);
        for (int i = 0; i < count; i++) maps.add(new MatchSetupMapView(buf.readUtf(), buf.readUtf(),
            buf.readVarInt(), buf.readVarInt(), buf.readBoolean(), readIssues(buf)));
        return new MatchSetupView(revision, roster, selected, total, timing, rules, advanced, role, participants, maps, readIssues(buf),
            buf.readEnum(net.methanium.veiled.config.model.LocatorBarMode.class),
            buf.readEnum(net.methanium.veiled.config.model.LocatorBarMode.class), buf.readBoolean());
    }

    public static void writeIssues(RegistryFriendlyByteBuf buf, List<MatchSetupIssueView> issues) {
        buf.writeVarInt(RoomProtocolLimits.requireSetupCollectionSize(issues.size()));
        for (var issue : issues) {
            buf.writeEnum(issue.severity()); buf.writeUtf(issue.code()); buf.writeUtf(issue.path());
            buf.writeEnum(issue.destination());
            buf.writeVarInt(RoomProtocolLimits.requireSetupCollectionSize(issue.arguments().size()));
            issue.arguments().forEach(buf::writeUtf);
        }
    }

    public static List<MatchSetupIssueView> readIssues(RegistryFriendlyByteBuf buf) {
        int count = size(buf);
        List<MatchSetupIssueView> issues = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            var severity = buf.readEnum(IssueSeverity.class);
            String code = buf.readUtf(), path = buf.readUtf();
            var destination = buf.readEnum(SetupIssueDestination.class);
            int argumentsCount = size(buf);
            List<String> arguments = new ArrayList<>(argumentsCount);
            for (int j = 0; j < argumentsCount; j++) arguments.add(buf.readUtf());
            issues.add(new MatchSetupIssueView(severity, code, path, destination, arguments));
        }
        return List.copyOf(issues);
    }

    private static int size(RegistryFriendlyByteBuf buf) {
        int size = buf.readVarInt();
        if (size < 0 || size > 4096) throw new IllegalArgumentException("Invalid match setup list size");
        return size;
    }
}
