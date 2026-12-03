package net.methanium.veiled.map.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.methanium.veiled.map.model.geometry.RectangleArea;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.Test;

class MapOpticalPaletteValidatorTest {
    @Test
    void reportsOnlyCapturedPlayableStatesWithARepresentativeLocation() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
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
    }

    @Test
    void wallTorchVariantsHaveEmissionAndVisibilityButUnknownTransport() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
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
}
