package net.methanium.veiled.infrastructure.navigation.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Cell;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Manifest;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Piece;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PathPreviewStoreTest {
    @TempDir Path scratch;

    @Test
    void pagesPastTheFormerLimitsAndPreservesIndependentDirections() throws Exception {
        var cell = new Cell(0, 0, 0);
        var link = new UUID(0, 0);
        var endpoint = new UUID(1, 0);
        var reverse = new UUID(2, 0);
        int longRoutePieces = 4_100;
        int routeCount = 530;
        var a = new Vec3(5, 6, 10);
        var b = new Vec3(6, 6, 10);

        try (var store = new PathPreviewStore(scratch, new Manifest(UUID.randomUUID(), "0".repeat(64), "1".repeat(64)))) {
            try (var writer = store.writer()) {
                for (int i = 0; i < longRoutePieces; i++) {
                    boolean even = i % 2 == 0;
                    writer.append(new Piece(link, endpoint, i, longRoutePieces, TraversalType.WALK.id(),
                        even ? List.of(a, b) : List.of(b, a), List.of()));
                }
                writer.append(new Piece(link, reverse, 0, 1, TraversalType.JUMP.id(), List.of(b, a), List.of()));
                for (int i = 1; i < routeCount; i++) {
                    writer.append(new Piece(new UUID(0, i), endpoint, 0, 1, TraversalType.WALK.id(), List.of(a, b), List.of()));
                }
            }

            int forwardPieces = 0;
            int reversePieces = 0;
            var links = new HashSet<UUID>();
            for (long sequence = 0;; sequence++) {
                var page = store.read(cell, sequence);
                for (var piece : page.pieces()) {
                    links.add(piece.linkId());
                    if (!piece.linkId().equals(link)) continue;
                    if (piece.fromId().equals(endpoint)) assertEquals(forwardPieces++, piece.index());
                    else if (piece.fromId().equals(reverse)) {
                        assertEquals(TraversalType.JUMP.id(), piece.traversalId());
                        reversePieces++;
                    }
                }
                if (!page.more()) break;
            }
            assertEquals(routeCount, links.size());
            assertEquals(longRoutePieces, forwardPieces);
            assertEquals(1, reversePieces);
            assertTrue(store.read(cell, Long.MAX_VALUE).pieces().isEmpty());
        }
    }

    @Test
    void aPieceCrossingACellBoundaryIsAvailableOnBothSides() throws Exception {
        var a = new Vec3(63.5, 0, 1);
        var b = new Vec3(64.5, 0, 1);
        var crossing = new Piece(UUID.randomUUID(), UUID.randomUUID(), 0, 1,
            TraversalType.WALK.id(), List.of(a, b), List.of());
        try (var store = new PathPreviewStore(scratch, new Manifest(UUID.randomUUID(), "0".repeat(64), "1".repeat(64)))) {
            try (var writer = store.writer()) {
                writer.append(crossing);
            }
            assertEquals(List.of(crossing), store.read(Cell.containing(a), 0).pieces());
            assertEquals(List.of(crossing), store.read(Cell.containing(b), 0).pieces());
        }
    }
}
