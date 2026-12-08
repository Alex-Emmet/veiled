package net.methanium.veiled.server.presentation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.publication.PublicationProducts.ProductRef;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublishedOpticalEvidence;
import net.methanium.veiled.map.validation.MapOpticalPaletteValidator;
import net.methanium.veiled.map.validation.StaticOpticalEvidence.Emitter;
import net.methanium.veiled.map.validation.StaticOpticalEvidence.Section;
import net.methanium.veiled.network.atmosphere.OpticalCaptureHintsPayload;
import net.methanium.veiled.network.atmosphere.OpticalCaptureHintsPayload.Candidate;
import net.methanium.veiled.network.atmosphere.OpticalCaptureHintsPayload.Identity;
import net.methanium.veiled.network.atmosphere.OpticalPublicationHintsPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;

public final class PublishedOpticalHints {
    private static final AttachmentType<PublishedOpticalHints> ATTACHMENT =
        AttachmentRegistry.create(Veiled.id("published_optical_hints"));

    private final Identity identity;
    private final OpticalPublicationHintsPayload.Product product;
    private final Map<Long, List<Emitter>> columns;
    private final Map<Long, Integer> exteriorSections;

    private PublishedOpticalHints(Identity identity, OpticalPublicationHintsPayload.Product product,
            Map<Long, List<Emitter>> columns, Map<Long, Integer> exteriorSections) {
        this.identity = identity;
        this.product = product;
        this.columns = columns;
        this.exteriorSections = exteriorSections;
    }

    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(OpticalCaptureHintsPayload.TYPE, OpticalCaptureHintsPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(OpticalPublicationHintsPayload.TYPE, OpticalPublicationHintsPayload.CODEC);
    }

    public static PublishedOpticalHints prepare(UUID publication, PublishedOpticalEvidence evidence, ProductRef receipt) {
        if (publication == null || evidence.status() != PublishedOpticalEvidence.Status.AVAILABLE) return null;

        var capture = evidence.capture();
        var columns = new HashMap<Long, List<Emitter>>();
        for (var emitter : capture.emitters()) {
            if (emitter.emitterRange() == null) continue;

            var column = columns.computeIfAbsent(ChunkPos.pack(emitter.x() >> 4, emitter.z() >> 4),
                ignored -> new ArrayList<>());
            if (column.size() < OpticalCaptureHintsPayload.MAX_CANDIDATES) column.add(emitter);
        }
        columns.replaceAll((key, rows) -> List.copyOf(rows));
        var exterior = new HashMap<Long, Integer>();
        var previous = new HashMap<Long, Integer>();
        for (var section : capture.sections().stream().filter(Section::exteriorAir)
                .sorted(Comparator.comparingInt(Section::y)).toList()) {
            long column = ChunkPos.pack(section.x(), section.z());
            var below = previous.put(column, section.y());
            if (below == null || below + 1 != section.y()) exterior.put(column, section.y());
        }
        var identity = new Identity(publication, capture.structuralDigest(), capture.catalogueFingerprint());
        var product = receipt == null ? null : new OpticalPublicationHintsPayload.Product(
            receipt.receipt().bindingDigest().hex(),
            PublicationReceiptBinding.digest("optical template", receipt.encodedTemplateId()).hex(), receipt.encodedRevision());
        return new PublishedOpticalHints(identity, product, Map.copyOf(columns), Map.copyOf(exterior));
    }

    public void attach(ServerLevel level) {
        level.setAttached(ATTACHMENT, this);
    }

    public static void sendChunk(ServerPlayer recipient, ServerLevel level, LevelChunk chunk) {
        var publication = level.getAttached(ATTACHMENT);
        if (publication == null || recipient.level() != level) return;

        boolean sendsProduct = publication.product != null
            && ServerPlayNetworking.canSend(recipient, OpticalPublicationHintsPayload.TYPE);
        if (!sendsProduct && !ServerPlayNetworking.canSend(recipient, OpticalCaptureHintsPayload.TYPE)) return;
        long column = chunk.getPos().pack();
        int exterior = publication.exteriorSections.getOrDefault(column, OpticalCaptureHintsPayload.NO_EXTERIOR_SECTION);
        var candidates = publication.columns.getOrDefault(column, List.of());
        if (candidates.isEmpty() && exterior == OpticalCaptureHintsPayload.NO_EXTERIOR_SECTION) return;

        var current = new ArrayList<Candidate>(candidates.size());
        for (var emitter : candidates) {
            var position = new BlockPos(emitter.x(), emitter.y(), emitter.z());
            var state = chunk.getBlockState(position);
            if (state.getLightEmission() > 0 && MapOpticalPaletteValidator.stateKey(state).equals(emitter.stateKey())) {
                current.add(new Candidate(position, Block.getId(state)));
            }
        }
        if (!current.isEmpty() || exterior != OpticalCaptureHintsPayload.NO_EXTERIOR_SECTION) {
            var hints = new OpticalCaptureHintsPayload(level.dimension().identifier(), publication.identity, chunk.getPos(), exterior, current);
            if (sendsProduct) ServerPlayNetworking.send(recipient, new OpticalPublicationHintsPayload(hints, publication.product));
            else ServerPlayNetworking.send(recipient, hints);
        }
    }
}
