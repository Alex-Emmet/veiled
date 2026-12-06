package net.methanium.veiled.map.publication;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.publication.PublicationRepository.Digest;
import net.methanium.veiled.map.validation.MapOpticalPaletteValidator;
import net.methanium.veiled.map.validation.StaticOpticalEvidence;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

public record PublishedOpticalEvidence(Status status, StaticOpticalEvidence capture) {
    public enum Status { AVAILABLE, UNPUBLISHED, INCOMPATIBLE }

    public static final int MAX_BYTES = 8 * 1024 * 1024;
    public static final PublishedOpticalEvidence UNPUBLISHED = new PublishedOpticalEvidence(Status.UNPUBLISHED, null);
    private static final int SCHEMA = 2;

    private record Payload(int schema, String worldSnapshot, StaticOpticalEvidence capture) {}

    public static byte[] encode(StaticOpticalEvidence capture, Digest snapshot, MapDefinition map) throws IOException {
        if (capture == null) return null;
        if (!StaticOpticalEvidence.catalogueMatches(capture)) throw new IOException("Optical metadata catalogue differs from the compiler");
        validateCoverage(capture, map);
        byte[] bytes = StrictJson.GSON.toJson(new Payload(SCHEMA, snapshot.hex(), capture)).getBytes(StandardCharsets.UTF_8);
        return bytes.length <= MAX_BYTES ? bytes : null;
    }

    public static PublishedOpticalEvidence read(byte[] bytes, Digest snapshot, MapDefinition map) {
        if (bytes == null) return UNPUBLISHED;
        try {
            if (bytes.length > MAX_BYTES) return incompatible();
            var root = StrictJson.parse(bytes);
            if (StrictJson.integer(root, "schema") != SCHEMA || !snapshot.hex().equals(root.get("worldSnapshot").getAsString())) {
                return incompatible();
            }
            var capture = StrictJson.GSON.fromJson(root.get("capture"), StaticOpticalEvidence.class);
            if (!StaticOpticalEvidence.catalogueMatches(capture)) return incompatible();
            validateCoverage(capture, map);
            return new PublishedOpticalEvidence(Status.AVAILABLE, capture);
        } catch (IOException | RuntimeException failure) {
            return incompatible();
        }
    }

    private static PublishedOpticalEvidence incompatible() {
        return new PublishedOpticalEvidence(Status.INCOMPATIBLE, null);
    }

    private static void validateCoverage(StaticOpticalEvidence capture, MapDefinition map) throws IOException {
        if (capture.minY() < map.verticalBounds().minY() || capture.maxY() > map.verticalBounds().maxY()) {
            throw new IOException("Optical coverage is outside the publication's vertical bounds");
        }
        var sections = new HashSet<Long>();
        var area = map.playArea();
        long coveredCells = 0;
        for (var section : capture.sections()) {
            int x = Math.multiplyExact(section.x(), 16);
            int y = Math.multiplyExact(section.y(), 16);
            int z = Math.multiplyExact(section.z(), 16);
            int height = Math.min(y + 15, capture.maxY()) - Math.max(y, capture.minY()) + 1;
            int columns = 0;
            for (int dz = 0; dz < 16; dz++) {
                for (int dx = 0; dx < 16; dx++) {
                    if (area.contains(x + dx, z + dz)) columns++;
                }
            }
            long key = SectionPos.asLong(section.x(), section.y(), section.z());
            if (height <= 0 || columns <= 0 || columns * height != section.coveredCells()
                    || section.exteriorAir() && section.coveredCells() != 4096 || !sections.add(key)) {
                throw new IOException("Invalid optical coverage section");
            }
            coveredCells += section.coveredCells();
        }

        var inventory = new HashMap<String, MapOpticalPaletteValidator.PaletteEntry>();
        long inventoryCells = 0;
        for (var entry : capture.inventory()) {
            var radius = entry.emitterRange();
            if (entry.occurrences() <= 0 || inventory.putIfAbsent(entry.stateKey(), entry) != null
                    || radius != null && (!Double.isFinite(radius) || radius <= 0.0 || radius > capture.emitterRange())) {
                throw new IOException("Invalid optical state inventory");
            }
            inventoryCells = Math.addExact(inventoryCells, entry.occurrences());
        }
        if (inventoryCells > coveredCells || capture.emitters().size() > inventoryCells) {
            throw new IOException("Optical inventory exceeds recorded coverage");
        }
        var emitterPositions = new HashSet<Long>();
        for (var emitter : capture.emitters()) {
            var entry = inventory.get(emitter.stateKey());
            if (emitter.y() < capture.minY() || emitter.y() > capture.maxY()
                    || !area.contains(emitter.x(), emitter.z())
                    || !sections.contains(SectionPos.asLong(emitter.x() >> 4, emitter.y() >> 4, emitter.z() >> 4))
                    || entry == null || emitter.evidence() == null
                    || emitter.evidence() != entry.paths().get(MapOpticalPaletteValidator.Path.LOCAL_EMISSION)
                    || !java.util.Objects.equals(emitter.emitterRange(), entry.emitterRange())
                    || !emitterPositions.add(BlockPos.asLong(emitter.x(), emitter.y(), emitter.z()))) {
                throw new IOException("Optical emitter is outside its admitted state or coverage");
            }
        }
    }
}
