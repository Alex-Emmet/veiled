package net.methanium.veiled.network;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.*;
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
        buf.writeVarInt(roster.instigators()); buf.writeVarInt(roster.possibleRoleCount());
        buf.writeBoolean(roster.valid());
        buf.writeNullable(view.selectedMapId(), (buffer, value) -> buffer.writeUtf(value));
        buf.writeVarInt(view.overrideCount()); buf.writeVarInt(view.timingOverrideCount());
        buf.writeVarInt(view.ruleOverrideCount()); buf.writeVarInt(view.advancedOverrideCount());
        buf.writeVarInt(view.maps().size());
        for (var map : view.maps()) {
            buf.writeUtf(map.id()); buf.writeUtf(map.displayName());
            buf.writeVarInt(map.playerSlots()); buf.writeVarInt(map.executionPositions());
            buf.writeBoolean(map.compatible()); writeIssues(buf, map.issues());
        }
        writeIssues(buf, view.issues());
    }

    private static MatchSetupView read(RegistryFriendlyByteBuf buf) {
        long revision = buf.readLong();
        var roster = new MatchSetupRosterView(buf.readNullable(buffer -> buffer.readUtf()),
            buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
            buf.readVarInt(), buf.readBoolean());
        String selected = buf.readNullable(buffer -> buffer.readUtf());
        int total = buf.readVarInt(), timing = buf.readVarInt(), rules = buf.readVarInt(), advanced = buf.readVarInt();
        int count = size(buf);
        List<MatchSetupMapView> maps = new ArrayList<>(count);
        for (int i = 0; i < count; i++) maps.add(new MatchSetupMapView(buf.readUtf(), buf.readUtf(),
            buf.readVarInt(), buf.readVarInt(), buf.readBoolean(), readIssues(buf)));
        return new MatchSetupView(revision, roster, selected, total, timing, rules, advanced, maps, readIssues(buf));
    }

    private static void writeIssues(RegistryFriendlyByteBuf buf, List<MatchSetupIssueView> issues) {
        buf.writeVarInt(issues.size());
        for (var issue : issues) {
            buf.writeEnum(issue.severity()); buf.writeUtf(issue.code()); buf.writeUtf(issue.path());
            buf.writeVarInt(issue.arguments().size()); issue.arguments().forEach(buf::writeUtf);
        }
    }

    private static List<MatchSetupIssueView> readIssues(RegistryFriendlyByteBuf buf) {
        int count = size(buf);
        List<MatchSetupIssueView> issues = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            var severity = buf.readEnum(IssueSeverity.class);
            String code = buf.readUtf(), path = buf.readUtf();
            int argumentsCount = size(buf);
            List<String> arguments = new ArrayList<>(argumentsCount);
            for (int j = 0; j < argumentsCount; j++) arguments.add(buf.readUtf());
            issues.add(new MatchSetupIssueView(severity, code, path, arguments));
        }
        return List.copyOf(issues);
    }

    private static int size(RegistryFriendlyByteBuf buf) {
        int size = buf.readVarInt();
        if (size < 0 || size > 4096) throw new IllegalArgumentException("Invalid match setup list size");
        return size;
    }
}
