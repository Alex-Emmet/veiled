package net.methanium.veiled.network.recap;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.presentation.recap.model.PersonalResult;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RecapArchiveManifestPayload(RecapArchiveWire.Attempt attempt,
        long generation, long terminalFact, long outcomeFact, Team winner, boolean aborted,
        PersonalResult personalResult, List<Section> sections) implements CustomPacketPayload {
    public static final Type<RecapArchiveManifestPayload> TYPE = new Type<>(Veiled.id("recap_archive_manifest_v1"));

    public record Section(RecapArchiveSection id, long rows, long pages, long bytes, String indexHash) {
        public Section {
            RecapProtocol.hash(indexHash);
            if (id == null || rows < 0 || pages < rows || bytes < pages || rows == 0 && pages != 0) {
                throw new IllegalArgumentException("Invalid recap archive section descriptor");
            }
        }
    }

    public RecapArchiveManifestPayload {
        Objects.requireNonNull(attempt);
        if (generation < 0 || terminalFact < 0 || outcomeFact < 0 || outcomeFact > terminalFact
                || winner == null || personalResult == null) throw new IllegalArgumentException("Invalid recap archive manifest");
        sections = List.copyOf(sections);
        var ids = EnumSet.noneOf(RecapArchiveSection.class);
        for (var section : sections) {
            if (!ids.add(section.id())) throw new IllegalArgumentException("Duplicate recap archive section descriptor");
        }
        if (ids.size() != RecapArchiveSection.values().length) throw new IllegalArgumentException("Incomplete recap section directory");
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, RecapArchiveManifestPayload> CODEC = StreamCodec.of((buf, value) -> {
        value.attempt.write(buf);
        buf.writeVarLong(value.generation);
        buf.writeVarLong(value.terminalFact);
        buf.writeVarLong(value.outcomeFact);
        buf.writeEnum(value.winner);
        buf.writeBoolean(value.aborted);
        buf.writeEnum(value.personalResult);
        buf.writeVarInt(value.sections.size());
        for (var section : value.sections) {
            buf.writeVarInt(section.id().tag());
            buf.writeVarLong(section.rows());
            buf.writeVarLong(section.pages());
            buf.writeVarLong(section.bytes());
            buf.writeUtf(section.indexHash(), 64);
        }
    }, buf -> {
        var attempt = RecapArchiveWire.Attempt.read(buf);
        long generation = buf.readVarLong(), terminal = buf.readVarLong(), outcome = buf.readVarLong();
        Team winner = buf.readEnum(Team.class);
        boolean aborted = buf.readBoolean();
        var personal = buf.readEnum(PersonalResult.class);
        int count = buf.readVarInt();
        if (count != RecapArchiveSection.values().length) throw new IllegalArgumentException("Invalid recap section count");
        var sections = new ArrayList<Section>(count);
        for (int i = 0; i < count; i++) sections.add(new Section(RecapArchiveWire.readSection(buf),
            buf.readVarLong(), buf.readVarLong(), buf.readVarLong(), buf.readUtf(64)));
        return new RecapArchiveManifestPayload(attempt,
            generation, terminal, outcome, winner, aborted, personal, sections);
    });

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
