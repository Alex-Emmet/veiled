package net.methanium.veiled.network.codec.cartography;

import net.methanium.veiled.map.authoring.progress.EditorSaveProgress;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class EditorSaveProgressCodec {
    private EditorSaveProgressCodec() {}

    public static void write(RegistryFriendlyByteBuf buffer, EditorSaveProgress value) {
        buffer.writeUUID(value.operationId());
        buffer.writeVarLong(value.sequence());
        buffer.writeEnum(value.purpose());
        buffer.writeEnum(value.origin());
        buffer.writeEnum(value.phase());
        buffer.writeEnum(value.outcome());
        buffer.writeEnum(value.finalization());
        buffer.writeBoolean(value.committedRevision() != null);
        if (value.committedRevision() != null) buffer.writeVarLong(value.committedRevision());
        if (value.phase() == EditorSaveProgress.Phase.COMPILING && value.outcome() == EditorSaveProgress.Outcome.RUNNING) {
            var compilation = value.compilation();
            buffer.writeVarLong(compilation == null ? 0 : compilation.total());
            if (compilation != null) buffer.writeVarLong(compilation.completed());
        }
    }

    public static EditorSaveProgress read(RegistryFriendlyByteBuf buffer) {
        var operation = buffer.readUUID();
        long sequence = buffer.readVarLong();
        var purpose = buffer.readEnum(EditorSaveProgress.Purpose.class);
        var origin = buffer.readEnum(EditorSaveProgress.Origin.class);
        var phase = buffer.readEnum(EditorSaveProgress.Phase.class);
        var outcome = buffer.readEnum(EditorSaveProgress.Outcome.class);
        var finalization = buffer.readEnum(EditorSaveProgress.Finalization.class);
        Long revision = buffer.readBoolean() ? buffer.readVarLong() : null;
        EditorSaveProgress.Units compilation = null;
        if (phase == EditorSaveProgress.Phase.COMPILING && outcome == EditorSaveProgress.Outcome.RUNNING) {
            long total = buffer.readVarLong();
            if (total != 0) compilation = new EditorSaveProgress.Units(buffer.readVarLong(), total);
        }
        return new EditorSaveProgress(operation, sequence, purpose, origin, phase, outcome, finalization, revision, compilation);
    }
}
