package net.methanium.veiled.map.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.methanium.veiled.map.model.geometry.RectangleArea;
import net.methanium.veiled.MinecraftTestBootstrap;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.Test;

class MapOpticalPaletteValidatorTest extends MinecraftTestBootstrap {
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
}
