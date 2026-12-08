package net.methanium.veiled.config.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NavigationConfigurationTest {
    @TempDir Path directory;

    @Test
    void legacySettingsKeepActiveValuesAndReportRetiredKeysWithoutRewritingTheFile() throws Exception {
        String legacy = """
            {"searchRadius":96,"verticalRange":24,"recheckTicks":10,"retryTicks":40,
             "maxVisitedNodes":700,"visibilityDistance":14.5}
            """;
        var path = Files.writeString(directory.resolve("navigation.json"), legacy);
        var warnings = new ArrayList<List<String>>();

        assertEquals(new NavigationSettings(700, 14.5), ConfigStore.loadNavigationSettings(path, warnings::add));
        assertEquals(List.of(List.of("searchRadius", "verticalRange", "recheckTicks", "retryTicks")), warnings);
        assertEquals(legacy, Files.readString(path));
    }

    @Test
    void acceptsQuotedVisibilityDistanceFromExistingFiles() throws Exception {
        var path = Files.writeString(directory.resolve("navigation.json"), """
            {"maxVisitedNodes":700,"visibilityDistance":"14.5"}
            """);
        assertEquals(new NavigationSettings(700, 14.5), ConfigStore.loadNavigationSettings(path, keys -> fail(keys.toString())));
    }

    @Test
    void newFilesGenerateOnlyActiveDefaultsAndAcceptPartialConfiguration() throws Exception {
        var path = directory.resolve("veiled/navigation.json");
        var defaults = NavigationSettings.defaults();
        assertEquals(defaults, ConfigStore.loadNavigationSettings(path, keys -> fail(keys.toString())));
        var json = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        assertEquals(Set.of("maxVisitedNodes", "visibilityDistance"), json.keySet());
        assertEquals(defaults, ConfigStore.loadNavigationSettings(path, keys -> fail(keys.toString())));

        Files.writeString(path, "{\"maxVisitedNodes\":100000}");
        assertEquals(new NavigationSettings(100_000, defaults.visibilityDistance()),
            ConfigStore.loadNavigationSettings(path, keys -> fail(keys.toString())));
        Files.writeString(path, "{\"maxVisitedNodes\":1,\"visibilityDistance\":128}");
        assertEquals(new NavigationSettings(1, 128), ConfigStore.loadNavigationSettings(path, keys -> fail(keys.toString())));
    }

    @Test
    void invalidActiveValuesAreRejected() throws Exception {
        var path = directory.resolve("navigation.json");
        var invalidMembers = List.of("\"maxVisitedNodes\":0", "\"maxVisitedNodes\":100001", "\"maxVisitedNodes\":3.5",
            "\"maxVisitedNodes\":\"700\"", "\"maxVisitedNodes\":null", "\"visibilityDistance\":0",
            "\"visibilityDistance\":128.1", "\"visibilityDistance\":1e999", "\"visibilityDistance\":false");
        for (String member : invalidMembers) {
            Files.writeString(path, "{" + member + "}");
            assertThrows(RuntimeException.class, () -> ConfigStore.loadNavigationSettings(path, keys -> fail(keys.toString())), member);
        }
    }
}
