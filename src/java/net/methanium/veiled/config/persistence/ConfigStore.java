package net.methanium.veiled.config.persistence;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.config.json.ExactIntegers;
import net.methanium.veiled.config.model.BoundaryPresentationSettings;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationSettings;

public final class ConfigStore {
    private static final Gson GSON = ExactIntegers.configure(new GsonBuilder()).setPrettyPrinting().create();
    private static final Path DIRECTORY = FabricLoader.getInstance().getConfigDir().resolve("veiled");
    private static final List<String> RETIRED_NAVIGATION_KEYS = List.of("searchRadius", "verticalRange", "recheckTicks", "retryTicks");

    private ConfigStore() {}

    public static NavigationSettings loadNavigationSettings() {
        try {
            return loadNavigationSettings(DIRECTORY.resolve("navigation.json"), retired ->
                net.methanium.veiled.Veiled.LOGGER.warn("Ignoring retired navigation.json settings: {}", String.join(", ", retired)));
        } catch (IOException | RuntimeException exception) {
            throw new IllegalStateException("Unable to load navigation settings", exception);
        }
    }

    static NavigationSettings loadNavigationSettings(Path path, Consumer<List<String>> reportRetired) throws IOException {
        var defaults = NavigationSettings.defaults();
        Files.createDirectories(path.getParent());
        if (Files.notExists(path)) {
            try {
                Files.writeString(path, GSON.toJson(defaults), StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
                return defaults;
            } catch (FileAlreadyExistsException ignored) {
                // Another writer created the file before the defaults were written.
            }
        }

        var object = Objects.requireNonNull(GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), JsonObject.class));
        int maxVisitedNodes = navigationNumber(object, "maxVisitedNodes", defaults.maxVisitedNodes(), Integer.class);
        double visibilityDistance = navigationNumber(object, "visibilityDistance", defaults.visibilityDistance(), Double.class);
        var settings = new NavigationSettings(maxVisitedNodes, visibilityDistance);
        var retired = RETIRED_NAVIGATION_KEYS.stream().filter(object::has).toList();
        if (!retired.isEmpty()) reportRetired.accept(retired);
        return settings;
    }

    private static <N extends Number> N navigationNumber(JsonObject object, String key, N defaultValue, Class<N> type) {
        if (!object.has(key)) return defaultValue;
        var value = object.get(key);
        if (!value.isJsonPrimitive() || value.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("Expected a numeric navigation setting: " + key);
        }
        return GSON.fromJson(value, type);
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
