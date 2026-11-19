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
        return new EditorSaveProgress(operation, sequence, purpose, origin, phase, outcome, finalization, revision);
    }
}
