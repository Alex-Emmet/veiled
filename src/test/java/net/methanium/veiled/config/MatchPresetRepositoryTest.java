package net.methanium.veiled.config;

import net.methanium.veiled.config.presets.MatchPresetRepository;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MatchPresetRepositoryTest {
    @Test void malformedInitialFileCanBeReloadedLater(@TempDir Path directory) throws Exception {
        var path = directory.resolve("match-presets.json");
        Files.writeString(path, "{ invalid json");
        var repository = new MatchPresetRepository(path);
        assertTrue(repository.all().isEmpty());
        assertTrue(repository.hasLoadError());

        Files.writeString(path, """
            [{"id":"quick","rosterPresetId":"auto_standard","mapId":null,"gameOverrides":{"freeDayTicks":1200}}]
            """);
        repository.reload();
        assertFalse(repository.hasLoadError());
        assertEquals("quick", repository.require("quick").id());
    }

    @Test void loadsFullPresetsWithoutConfusingThemWithRosterPresets(@TempDir Path directory) throws Exception {
        var path = directory.resolve("match-presets.json");
        var repository = new MatchPresetRepository(path);
        assertTrue(repository.all().isEmpty());
        Files.writeString(path, """
            [{"id":"quick","rosterPresetId":"auto_standard","mapId":null,"gameOverrides":{"freeDayTicks":1200}}]
            """);
        repository.reload();
        var preset = repository.require("quick");
        assertEquals("auto_standard", preset.rosterPresetId());
        assertNull(preset.mapId());
        assertEquals(1200L, preset.gameOverrides().freeDayTicks());
        Files.writeString(path, """
            [{"id":"broken","rosterPresetId":"auto_standard"}]
            """);
        assertThrows(IllegalStateException.class, repository::reload);
        assertSame(preset, repository.require("quick"));
    }
}
