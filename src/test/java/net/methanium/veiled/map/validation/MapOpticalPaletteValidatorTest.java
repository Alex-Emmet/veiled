package net.methanium.veiled.map.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.util.List;
import net.methanium.veiled.map.fixtures.MapFixtures;
import net.methanium.veiled.map.model.geometry.RectangleArea;
import net.methanium.veiled.MinecraftTestBootstrap;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublishedOpticalEvidence;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.Test;

class MapOpticalPaletteValidatorTest extends MinecraftTestBootstrap {
    @Test
    void exteriorAirRequiresEveryCellOfThePublishedSection() {
        var palette = new MapOpticalPaletteValidator(new RectangleArea(0, 0, 31, 15), 0, 31);
        for (int section = 0; section < 3; section++) {
            palette.beginSection(section == 2 ? 16 : 0, section == 1 ? 16 : 0, 0);
            int kind = section;
            fillSection(palette, (x, y, z) -> {
                boolean corner = x == 15 && y == 15 && z == 15;
                if (kind == 2 && corner) return null;
                return kind == 1 && corner ? Blocks.STONE.defaultBlockState() : Blocks.CAVE_AIR.defaultBlockState();
            });
            palette.finishSection(ByteBuffer.wrap(new byte[] {(byte) section}));
        }

        var sections = palette.report().staticEvidence().sections();
        assertTrue(sections.get(0).exteriorAir());
        assertFalse(sections.get(1).exteriorAir());
        assertFalse(sections.get(2).exteriorAir());
    }

    @Test
    void capturedOpticalMetadataValidatesCoverageAndWorldIdentity() throws Exception {
        var map = MapFixtures.portableArena("optical", "Optical metadata", 7);
        var palette = new MapOpticalPaletteValidator(map.playArea(), map.verticalBounds().minY(), map.verticalBounds().maxY());
        palette.beginSection(0, 0, 0);
        var air = Blocks.AIR.defaultBlockState();
        var light = Blocks.GLOWSTONE.defaultBlockState();
        fillSection(palette, (x, y, z) -> y == 5 && (x == 8 && z == 8 || x == 0 && z == 0) ? light : air);
        palette.finishSection(ByteBuffer.wrap(new byte[] {1}));
        var evidence = palette.report().staticEvidence();
        assertNotNull(evidence);
        assertEquals(1, evidence.sections().size());
        assertTrue(evidence.sections().getFirst().coveredCells() < 4096);
        assertEquals(List.of(new StaticOpticalEvidence.Emitter(8, 5, 8, "minecraft:glowstone",
            MapOpticalPaletteValidator.Evidence.DECLARED, 6.0)), evidence.emitters());

        var snapshot = PublicationReceiptBinding.digest("optical", "world");
        byte[] encoded = PublishedOpticalEvidence.encode(evidence, snapshot, map);
        var decoded = PublishedOpticalEvidence.read(encoded, snapshot, map);
        assertEquals(PublishedOpticalEvidence.Status.AVAILABLE, decoded.status());
        assertEquals(evidence, decoded.capture());
        var wrongWorld = PublishedOpticalEvidence.read(encoded, PublicationReceiptBinding.digest("replaced"), map);
        assertEquals(PublishedOpticalEvidence.Status.INCOMPATIBLE, wrongWorld.status());
        assertNull(wrongWorld.capture());
    }

    @Test
    void reportsOnlyCapturedPlayableStatesWithARepresentativeLocation() {
        var palette = new MapOpticalPaletteValidator(new RectangleArea(0, 0, 6, 6), 4, 8);
        var torch = Blocks.WALL_TORCH.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST);

        palette.beginSection(0, 0, 0);
        palette.accept(1, 4, 2, torch);
        palette.accept(2, 8, 2, torch);
        palette.accept(2, 9, 2, torch);
        palette.accept(7, 4, 2, torch);
        palette.accept(3, 5, 2, Blocks.ANDESITE.defaultBlockState());

        var report = palette.report();
        assertNotNull(report);
        assertTrue(report.fingerprint().matches("[0-9a-f]{64}"));
        assertTrue(report.warnings().stream().allMatch(issue -> issue.severity() == IssueSeverity.WARNING));
        assertTrue(report.warnings().stream().noneMatch(issue -> issue.path().contains("andesite")));
        assertEquals(1, report.warnings().size());
        var warning = report.warnings().getFirst();
        assertEquals("map.optical.catalogue_transport", warning.code());
        assertEquals(List.of("minecraft:wall_torch:facing=west", "2"), warning.arguments());
        assertEquals(new IssueLocation(1, 4, 2), warning.location());

        assertEquals(2, report.inventory().size());
        var capturedTorch = report.inventory().getFirst();
        assertEquals(2, capturedTorch.occurrences());
        assertEquals(warning.location(), capturedTorch.example());
        assertEquals(MapOpticalPaletteValidator.Evidence.REQUIRES_CLIENT,
            capturedTorch.paths().get(MapOpticalPaletteValidator.Path.LOCAL_EMISSION));
        assertEquals(MapOpticalPaletteValidator.Evidence.UNKNOWN,
            capturedTorch.paths().get(MapOpticalPaletteValidator.Path.SECONDARY_TRANSPORT));
    }

    @Test
    void wallTorchVariantsHaveEmissionAndVisibilityButUnknownTransport() {
        var palette = new MapOpticalPaletteValidator(new RectangleArea(0, 0, 15, 15), 0, 0);
        palette.beginSection(0, 0, 0);
        int x = 0;
        for (var block : List.of(Blocks.WALL_TORCH, Blocks.SOUL_WALL_TORCH, Blocks.REDSTONE_WALL_TORCH)) {
            for (var direction : Direction.Plane.HORIZONTAL) {
                var state = block.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, direction);
                palette.accept(x++, 0, 0, state);
            }
        }

        var report = palette.report();
        assertNotNull(report);
        assertEquals(x, report.warnings().size());
        assertTrue(report.warnings().stream().allMatch(issue -> issue.code().equals("map.optical.catalogue_transport")));
    }

    @Test
    void boundarySurfaceSupportDependsOnTheExactStateAndClientGeometry() {
        var palette = new MapOpticalPaletteValidator(new RectangleArea(0, 0, 15, 15), 0, 0);
        var trapdoor = Blocks.OAK_TRAPDOOR.defaultBlockState();
        palette.beginSection(0, 0, 0);
        palette.accept(0, 0, 0, trapdoor);
        palette.accept(1, 0, 0, trapdoor.setValue(BlockStateProperties.WATERLOGGED, true));

        var report = palette.report();
        assertNotNull(report);
        assertEquals(2, report.inventory().size());
        for (var entry : report.inventory()) {
            boolean dry = entry.stateKey().contains(":waterlogged=false");
            assertEquals(dry ? MapOpticalPaletteValidator.Evidence.REQUIRES_CLIENT : MapOpticalPaletteValidator.Evidence.UNKNOWN,
                entry.paths().get(MapOpticalPaletteValidator.Path.SECONDARY_SURFACE));
        }
    }

    @Test
    void retainsInventoryBeyondTheWarningDisplayLimit() {
        var palette = new MapOpticalPaletteValidator(new RectangleArea(0, 0, 15, 15), 0, 0);
        var states = Blocks.OAK_STAIRS.getStateDefinition().getPossibleStates();
        palette.beginSection(0, 0, 0);
        for (int i = 0; i < states.size(); i++) palette.accept(i % 16, 0, i / 16, states.get(i));

        var report = palette.report();
        assertNotNull(report);
        assertEquals(states.size(), report.inventory().size());
        assertTrue(report.inventory().size() > report.warnings().size());
        assertEquals("map.optical.catalogue_omitted", report.warnings().getLast().code());
    }

    // A null state leaves that cell unvisited.
    private static void fillSection(MapOpticalPaletteValidator palette, CellState state) {
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    var block = state.at(x, y, z);
                    if (block != null) palette.accept(x, y, z, block);
                }
            }
        }
    }

    private interface CellState {
        BlockState at(int x, int y, int z);
    }
}
