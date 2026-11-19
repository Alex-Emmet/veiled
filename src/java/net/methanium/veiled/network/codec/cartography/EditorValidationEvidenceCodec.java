package net.methanium.veiled.network.codec.cartography;

import java.util.ArrayList;
import java.util.EnumMap;
import net.methanium.veiled.map.authoring.diagnostic.EditorValidationEvidence;
import net.methanium.veiled.map.authoring.diagnostic.ValidationPass;
import net.methanium.veiled.map.authoring.diagnostic.ValidationStamp;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class EditorValidationEvidenceCodec {
    private EditorValidationEvidenceCodec() {}
    public static void write(RegistryFriendlyByteBuf buffer, EditorValidationEvidence evidence, int issueCount) {
        boolean present = evidence.sources().size() == issueCount && evidence.current().draftRevision() >= 0;
        buffer.writeBoolean(present);
        if (!present) return;
        stamp(buffer, evidence.current());
        buffer.writeVarLong(evidence.positionalGeneration());
        buffer.writeUUID(evidence.reportId()); buffer.writeVarInt(evidence.offset()); buffer.writeVarInt(evidence.total());
        buffer.writeVarInt(evidence.errors()); buffer.writeVarInt(evidence.warnings());
        buffer.writeVarInt(evidence.completed().size());
        evidence.completed().forEach((pass, value) -> { buffer.writeEnum(pass); stamp(buffer, value); });
        evidence.sources().forEach(buffer::writeEnum);
        for (int i = 0; i < issueCount; i++) buffer.writeBoolean(evidence.ambiguous().contains(i));
    }
    public static EditorValidationEvidence read(RegistryFriendlyByteBuf buffer, int issueCount) {
        if (!buffer.readBoolean()) return EditorValidationEvidence.EMPTY;
        var current = stamp(buffer);
        long positionalGeneration = buffer.readVarLong();
        var reportId = buffer.readUUID(); int offset = buffer.readVarInt(), total = buffer.readVarInt();
        int errors = buffer.readVarInt(), warnings = buffer.readVarInt();
        if (offset < 0 || total < 0 || offset > total || issueCount > total - offset || errors < 0 || warnings < 0) throw new IllegalArgumentException("Invalid validation page");
        int size = buffer.readVarInt();
        if (size < 0 || size > ValidationPass.values().length) throw new IllegalArgumentException("Invalid validation coverage count");
        var completed = new EnumMap<ValidationPass, ValidationStamp>(ValidationPass.class);
        for (int i = 0; i < size; i++) {
            var pass = buffer.readEnum(ValidationPass.class);
            if (completed.put(pass, stamp(buffer)) != null) throw new IllegalArgumentException("Duplicate validation pass");
        }
        var sources = new ArrayList<ValidationPass>(issueCount);
        for (int i = 0; i < issueCount; i++) sources.add(buffer.readEnum(ValidationPass.class));
        var ambiguous = new java.util.HashSet<Integer>();
        for (int i = 0; i < issueCount; i++) if (buffer.readBoolean()) ambiguous.add(i);
        return new EditorValidationEvidence(current, completed, sources, positionalGeneration, reportId, offset, total, errors, warnings, ambiguous);
    }
    private static void stamp(RegistryFriendlyByteBuf buffer, ValidationStamp stamp) {
        buffer.writeVarLong(stamp.draftRevision()); buffer.writeVarLong(stamp.worldRevision()); buffer.writeVarLong(stamp.cartographyRevision());
    }
    private static ValidationStamp stamp(RegistryFriendlyByteBuf buffer) {
        return new ValidationStamp(buffer.readVarLong(), buffer.readVarLong(), buffer.readVarLong());
    }
}
