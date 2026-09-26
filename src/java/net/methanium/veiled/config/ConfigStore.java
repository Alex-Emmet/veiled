package net.methanium.veiled.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;

import net.fabricmc.loader.api.FabricLoader;

import static net.methanium.veiled.config.VeiledTicks.*;

public final class ConfigStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path DIRECTORY = FabricLoader.getInstance().getConfigDir().resolve("veiled");
    private static final Path WAITING = DIRECTORY.resolve("waiting.json");

    private ConfigStore() {}

    public static WaitingConfig loadWaitingConfig() {
        try {
            Files.createDirectories(DIRECTORY);
            if (!Files.exists(WAITING)) {
                WaitingConfig defaults = createDefaults();
                saveWaitingConfig(defaults);
                return defaults;
            }
            var json = JsonParser.parseString(
                Files.readString(WAITING, StandardCharsets.UTF_8)
            ).getAsJsonObject();
            if (json.has("gameConfig") && !json.has("gameOverrides")) {
                GameConfig old = GSON.fromJson(json.get("gameConfig"), GameConfig.class);
                WaitingConfig migrated = new WaitingConfig(
                    json.has("mapId") ? json.get("mapId").getAsString() : null,
                    json.has("presetId") ? json.get("presetId").getAsString() : null,
                    json.has("rolePool") ? GSON.fromJson(json.get("rolePool"), RolePoolConfig.class)
                        : RolePoolConfig.allEnabled(),
                    GameConfigOverrides.all(old));
                ConfigValidator.validate(migrated);
                saveWaitingConfig(migrated);
                return migrated;
            }
            WaitingConfig config = GSON.fromJson(json, WaitingConfig.class);
            ConfigValidator.validate(config);
            return config;
        } catch (IOException | RuntimeException exception) {
            throw new IllegalStateException("Unable to load Veiled configuration", exception);
        }
    }

    public static void saveWaitingConfig(WaitingConfig config) {
        ConfigValidator.validate(config);
        try {
            Files.createDirectories(DIRECTORY);
            Path temporary = WAITING.resolveSibling("waiting.json.tmp");
            Files.writeString(temporary, GSON.toJson(config), StandardCharsets.UTF_8);
            try {
                Files.move(temporary, WAITING, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, WAITING, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to save Veiled configuration", exception);
        }
    }

    private static WaitingConfig createDefaults() {
        return new WaitingConfig("development", "auto_standard", RolePoolConfig.allEnabled(),
            GameConfigOverrides.none());
    }

}
