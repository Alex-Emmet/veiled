package net.methanium.veiled.client.recap;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class RecapPresentationSettingsTest {
    @TempDir Path directory;

    @Test void persistsDefaultsAndLoadsAccessibilityChoices() throws Exception {
        Path file = directory.resolve("veiled/recap.json");
        assertEquals(RecapPresentationSettings.DEFAULT, RecapPresentationSettings.load(file));
        assertTrue(Files.exists(file));
        Files.writeString(file, """
            {"summaryMinimumSeconds": 0, "historyMinimumSeconds": 2, "reducedMotion": true}
            """);
        var settings = RecapPresentationSettings.load(file);
        assertEquals(Duration.ZERO, settings.summaryMinimumDisplay());
        assertEquals(Duration.ofSeconds(2), settings.historyMinimumDisplay());
        assertTrue(settings.reducedMotion());
    }

    @Test void invalidConfigDoesNotTrapTheClient() throws Exception {
        Path file = directory.resolve("recap.json");
        Files.writeString(file, "{\"summaryMinimumSeconds\": -1, \"historyMinimumSeconds\": 0, \"reducedMotion\": false}");
        assertEquals(RecapPresentationSettings.DEFAULT, RecapPresentationSettings.load(file));
        Files.writeString(file, "not json");
        assertEquals(RecapPresentationSettings.DEFAULT, RecapPresentationSettings.load(file));
    }
}
