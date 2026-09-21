package net.methanium.veiled.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.fabricmc.loader.api.FabricLoader;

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
            JsonObject json = JsonParser.parseString(
                Files.readString(WAITING, StandardCharsets.UTF_8)
            ).getAsJsonObject();
            JsonObject gameConfig = json.getAsJsonObject("gameConfig");
            if (!gameConfig.has("voterTurnMinTicks")
                    || !gameConfig.has("voterTurnMaxTicks")) {
                long oldValue = gameConfig.has("voterTurnTicks")
                    ? gameConfig.get("voterTurnTicks").getAsLong()
                    : 100L;
                gameConfig.addProperty("voterTurnMinTicks", oldValue);
                gameConfig.addProperty(
                    "voterTurnMaxTicks",
                    oldValue == 100L ? 200L : oldValue
                );
                gameConfig.remove("voterTurnTicks");
            }
            if (!gameConfig.has("shabalothReviveChance")) gameConfig.addProperty("shabalothReviveChance", 0.5);
            if (!gameConfig.has("mayorRedirectChance")) gameConfig.addProperty("mayorRedirectChance", 0.5);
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
        WaitingConfig config = new WaitingConfig();
        config.setMapId("development");
        config.setPresetId("auto_standard");
        config.setGameConfig(new GameConfig(
            40, 1200,
            200, 1200, 200,
            100, 200,
            40, 200,
            200, 1200,
            100, 40, 0.15,
            1, 2, 2,
            40,
            20, 100));
        return config;
    }
}
