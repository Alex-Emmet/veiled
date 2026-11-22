package net.methanium.veiled.config.persistence;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.validation.ConfigValidator;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore;

public final class LegacyWaitingConfigDecoder {
    private LegacyWaitingConfigDecoder() {}

    public static WaitingConfig read(Path path) throws IOException {
        var bytes = AtomicDocumentStore.readBytes(path, WaitingConfigCodec.MAX_BYTES);
        return bytes.isPresent() ? decode(StrictJson.parse(bytes.orElseThrow())) : defaults();
    }

    static WaitingConfig decode(JsonObject source) throws IOException {
        if (!java.util.Set.of("mapId", "roster", "gameOverrides", "gameConfig").containsAll(source.keySet())) {
            throw new IOException("Unknown legacy waiting configuration fields");
        }
        var json = source.deepCopy();
        if (json.has("mapId")) WaitingConfigCodec.nullableString(json, "mapId");

        if (json.has("gameOverrides") && !json.get("gameOverrides").isJsonNull()) {
            var overrides = WaitingConfigCodec.object(json, "gameOverrides");
            if (!overrides.has("triggeredPromptTimeoutTicks") && overrides.has("nightResolutionPromptTicks")) {
                overrides.add("triggeredPromptTimeoutTicks", overrides.get("nightResolutionPromptTicks"));
            }
            overrides.remove("nightResolutionPromptTicks");
            overrides.remove("positionGraceTicks");
            WaitingConfigCodec.validateLocatorBarMode(overrides);
        }

        if (json.has("roster") && !json.get("roster").isJsonNull()) {
            var roster = WaitingConfigCodec.object(json, "roster");
            if (!roster.has("automaticallyAdapt")) {
                roster.addProperty("automaticallyAdapt", roster.has("sourcePresetId") && !roster.get("sourcePresetId").isJsonNull());
            }
        }

        try {
            var config = WaitingConfigCodec.GSON.fromJson(json, WaitingConfig.class);
            if (json.has("gameConfig") && !json.has("gameOverrides")) {
                GameConfig game = migrateGameConfig(WaitingConfigCodec.object(json, "gameConfig"));
                config = config.withGameOverrides(GameConfigOverrides.all(game));
            }
            ConfigValidator.validate(config);
            return config;
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid legacy waiting configuration", invalid);
        }
    }

    private static GameConfig migrateGameConfig(JsonObject json) throws IOException {
        WaitingConfigCodec.validateLocatorBarMode(json);
        var gson = WaitingConfigCodec.GSON;
        if (!json.has("voterTurnStepTicks")) return LegacyGameConfigMigration.fromTiming(gson, json);

        var standard = gson.toJsonTree(GameConfigs.standard()).getAsJsonObject();
        for (String key : List.of("maxNominationsByPlayer", "maxNominationsOfPlayer", "maxEarlyEndCallsByPlayer",
                "earlyEndVoteTicks", "defenderVoiceGain", "nominationReturnToSeatsTicks", "hitmanShowProgress",
                "provocateurCopiesNightInformation")) {
            if (!json.has(key)) json.add(key, standard.get(key));
        }
        return gson.fromJson(json, GameConfig.class);
    }

    static WaitingConfig defaults() {
        return new WaitingConfig(null, null, null);
    }
}
