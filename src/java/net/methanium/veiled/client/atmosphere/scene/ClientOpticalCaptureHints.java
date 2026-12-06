package net.methanium.veiled.client.atmosphere.scene;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.methanium.veiled.client.network.ClientPayloadDispatch;
import net.methanium.veiled.map.validation.MapOpticalPaletteValidator;
import net.methanium.veiled.network.atmosphere.OpticalCaptureHintsPayload;
import net.methanium.veiled.network.atmosphere.OpticalCaptureHintsPayload.Candidate;
import net.methanium.veiled.network.atmosphere.OpticalCaptureHintsPayload.Identity;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

public final class ClientOpticalCaptureHints {
    private static final int MAX_COLUMNS = 1024;
    private static final Long2ObjectLinkedOpenHashMap<Column> columns = new Long2ObjectLinkedOpenHashMap<>();
    private static ClientLevel level;
    private static Identity identity;
    private static boolean incompatible;

    private record Column(LevelChunk chunk, Int2ObjectOpenHashMap<List<Candidate>> sections, int exteriorSection) {}

    record Exterior(Identity identity, LevelChunk chunk, int floorY) {}

    private ClientOpticalCaptureHints() {}

    public static void register() {
        ClientPayloadDispatch.register(OpticalCaptureHintsPayload.TYPE, (payload, context) ->
            receive(context.client().level, payload));
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, next) -> clear(next));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear(null));
        ClientChunkEvents.CHUNK_LOAD.register(ClientOpticalCaptureHints::forget);
        ClientChunkEvents.CHUNK_UNLOAD.register(ClientOpticalCaptureHints::forget);
    }

    private static void forget(ClientLevel changed, LevelChunk chunk) {
        if (changed == level && chunk != null) columns.remove(chunk.getPos().pack());
    }

    private static void clear(ClientLevel next) {
        columns.clear();
        level = next;
        identity = null;
        incompatible = false;
    }

    private static void receive(ClientLevel current, OpticalCaptureHintsPayload payload) {
        if (current == null || !current.dimension().identifier().equals(payload.dimension())) return;
        var pos = payload.chunk();
        var chunk = current.getChunkSource().getChunk(pos.x(), pos.z(), ChunkStatus.FULL, false);
        if (chunk == null) return;

        if (current != level || !payload.identity().equals(identity)) {
            clear(current);
            identity = payload.identity();
            incompatible = !identity.structuralDigest().matches("[0-9a-f]{64}")
                || !MapOpticalPaletteValidator.catalogueMatches(identity.catalogueFingerprint());
        }
        if (incompatible) return;

        var sections = new Int2ObjectOpenHashMap<List<Candidate>>();
        for (var candidate : payload.candidates()) {
            var position = candidate.position();
            if (!ChunkPos.containing(position).equals(pos) || current.isOutsideBuildHeight(position.getY())) continue;

            sections.computeIfAbsent(position.getY() >> 4, ignored -> new ArrayList<>()).add(candidate);
        }
        int exterior = payload.exteriorSection();
        if (exterior < current.getMinSectionY() || exterior > current.getMaxSectionY()) {
            exterior = OpticalCaptureHintsPayload.NO_EXTERIOR_SECTION;
        }
        if (sections.isEmpty() && exterior == OpticalCaptureHintsPayload.NO_EXTERIOR_SECTION) return;

        columns.putAndMoveToLast(pos.pack(), new Column(chunk, sections, exterior));
        if (columns.size() > MAX_COLUMNS) columns.removeFirst();
    }

    static boolean prefers(ClientLevel current, long section) {
        if (current != level || columns.isEmpty()) return false;
        int x = SectionPos.x(section), z = SectionPos.z(section);
        var column = columns.get(ChunkPos.pack(x, z));
        if (column == null) return false;
        var candidates = column.sections().get(SectionPos.y(section));
        if (candidates == null) return false;
        var chunk = current.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
        if (column.chunk() != chunk) return false;

        // A hint affects scheduling only after the current chunk confirms its state.
        for (var candidate : candidates) {
            var state = chunk.getBlockState(candidate.position());
            if (state.getLightEmission() > 0 && Block.getId(state) == candidate.blockStateId()) return true;
        }
        return false;
    }

    static Exterior exterior(ClientLevel current, int x, int z) {
        if (current != level || incompatible) return null;
        var column = columns.get(ChunkPos.pack(x, z));
        if (column == null || column.exteriorSection() == OpticalCaptureHintsPayload.NO_EXTERIOR_SECTION) return null;
        var chunk = current.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
        if (chunk != column.chunk() || !chunk.getBlockEntities().isEmpty()) return null;

        for (int section = column.exteriorSection(); section <= current.getMaxSectionY(); section++) {
            if (!chunk.getSection(current.getSectionIndexFromSectionY(section)).hasOnlyAir()) return null;
        }
        return new Exterior(identity, chunk, column.exteriorSection() << 4);
    }

    static String status(ClientLevel current) {
        if (current == level && incompatible) return "catalogue-mismatch";
        return current != level || columns.isEmpty() ? "unavailable" : "available";
    }
}
