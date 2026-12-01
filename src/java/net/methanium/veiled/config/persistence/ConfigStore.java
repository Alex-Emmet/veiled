package net.methanium.veiled.config.persistence;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.Supplier;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.config.json.ExactIntegers;
import net.methanium.veiled.config.model.BoundaryPresentationSettings;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationSettings;

public final class ConfigStore {
    private static final Gson GSON = ExactIntegers.configure(new GsonBuilder()).setPrettyPrinting().create();
    private static final Path DIRECTORY = FabricLoader.getInstance().getConfigDir().resolve("veiled");

    private ConfigStore() {}

    public static NavigationSettings loadNavigationSettings() {
        try {
            return loadSettings("navigation.json", NavigationSettings.class, NavigationSettings::defaults);
        } catch (IOException | RuntimeException exception) {
            throw new IllegalStateException("Unable to load navigation settings", exception);
        }
    }

    public static long loadNavigationCacheBudget() throws IOException {
        var path = DIRECTORY.resolve("navigation-cache.json");
        if (Files.notExists(path)) return 0;
        Long bytes = GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), Long.class);
        if (bytes == null || bytes < 0) throw new IOException("Invalid navigation cache byte budget");
        return bytes;
    }

    public static BoundaryPresentationSettings loadBoundaryPresentationSettings() {
        try {
            return loadSettings("boundary.json", BoundaryPresentationSettings.class, () -> BoundaryPresentationSettings.DEFAULT);
        } catch (IOException | RuntimeException exception) {
            net.methanium.veiled.Veiled.LOGGER.warn("Unable to load boundary presentation settings", exception);
            return BoundaryPresentationSettings.DEFAULT;
        }
    }

    private static <T> T loadSettings(String filename, Class<T> type, Supplier<T> createDefaults) throws IOException {
        var path = DIRECTORY.resolve(filename);
        Files.createDirectories(DIRECTORY);
        if (!Files.exists(path)) {
            T defaults = createDefaults.get();
            Files.writeString(path, GSON.toJson(defaults), StandardCharsets.UTF_8);
            return defaults;
        }
        return Objects.requireNonNull(GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), type));
    }
}
