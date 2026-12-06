package net.methanium.veiled.network.atmosphere;

import io.netty.buffer.ByteBuf;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ChunkPos;

public record OpticalCaptureHintsPayload(Identifier dimension, Identity identity, ChunkPos chunk,
        int exteriorSection, List<Candidate> candidates) implements CustomPacketPayload {
    public static final Type<OpticalCaptureHintsPayload> TYPE = new Type<>(Veiled.id("optical_capture_hints_v2"));
    public static final int MAX_CANDIDATES = 64;
    public static final int NO_EXTERIOR_SECTION = Integer.MIN_VALUE;

    public record Identity(UUID publication, String structuralDigest, String catalogueFingerprint) {
        private static final StreamCodec<ByteBuf, String> DIGEST = ByteBufCodecs.stringUtf8(64);
        private static final StreamCodec<ByteBuf, Identity> CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, Identity::publication,
            DIGEST, Identity::structuralDigest,
            DIGEST, Identity::catalogueFingerprint,
            Identity::new);
    }

    public record Candidate(BlockPos position, int blockStateId) {
        private static final StreamCodec<ByteBuf, Candidate> CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, Candidate::position,
            ByteBufCodecs.VAR_INT, Candidate::blockStateId,
            Candidate::new);
    }

    public static final StreamCodec<ByteBuf, OpticalCaptureHintsPayload> CODEC = StreamCodec.composite(
        Identifier.STREAM_CODEC, OpticalCaptureHintsPayload::dimension,
        Identity.CODEC, OpticalCaptureHintsPayload::identity,
        ChunkPos.STREAM_CODEC, OpticalCaptureHintsPayload::chunk,
        ByteBufCodecs.VAR_INT, OpticalCaptureHintsPayload::exteriorSection,
        Candidate.CODEC.apply(ByteBufCodecs.list(MAX_CANDIDATES)), OpticalCaptureHintsPayload::candidates,
        OpticalCaptureHintsPayload::new);

    public OpticalCaptureHintsPayload {
        candidates = List.copyOf(candidates);
    }

    @Override public Type<OpticalCaptureHintsPayload> type() { return TYPE; }
}
