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

    private record LegacyGameConfig(long morningTicks, long freeDayTicks, long meetingPositioningTicks,
            long meetingTicks, long postNominationMinimumTicks, long voterTurnMinTicks, long voterTurnMaxTicks,
            long returnHomeTicks, long nightMinimumTicks, long positionGraceTicks, long positionPullTicks,
            double pullStrength, int configuredExecutionSlots, int deadYesVoteLimit, long gameEndTicks,
            long nominationDelayTicks, long executionPositioningTicks, long executionIntervalTicks,
            long nightResolutionPromptTicks, long eventSplashTicks) {}

    private ConfigStore() {}

    public static boolean waitingConfigExists() { return Files.isRegularFile(WAITING); }

    public static WaitingConfig loadWaitingConfig() {
        try {
            Files.createDirectories(DIRECTORY);
            if (!Files.exists(WAITING)) {
                return createDefaults();
            }
            var json = JsonParser.parseString(
                Files.readString(WAITING, StandardCharsets.UTF_8)
            ).getAsJsonObject();
            if (json.has("gameOverrides") && json.get("gameOverrides").isJsonObject()) {
                var overrides = json.getAsJsonObject("gameOverrides");
                if (!overrides.has("triggeredPromptTimeoutTicks")
                        && overrides.has("nightResolutionPromptTicks")) {
                    overrides.add("triggeredPromptTimeoutTicks", overrides.get("nightResolutionPromptTicks"));
                }
                overrides.remove("nightResolutionPromptTicks");
                overrides.remove("positionGraceTicks");
            }
            if (json.has("gameConfig") && !json.has("gameOverrides")) {
                GameConfig old = migrateLegacyGameConfig(json.getAsJsonObject("gameConfig"));
                WaitingConfig migrated = new WaitingConfig(
                    json.has("mapId") ? json.get("mapId").getAsString() : null,
                    WaitingRosterConfig.empty(),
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

    private static GameConfig migrateLegacyGameConfig(com.google.gson.JsonObject json) {
        if (json.has("voterTurnStepTicks")) {
            var standard = GSON.toJsonTree(GameConfigs.standard()).getAsJsonObject();
            for (String key : java.util.List.of("maxNominationsByPlayer", "maxNominationsOfPlayer",
                    "maxEarlyEndCallsByPlayer", "earlyEndVoteTicks", "defenderVoiceGain",
                    "nominationReturnToSeatsTicks",
                    "hitmanShowProgress", "provocateurCopiesNightInformation")) {
                if (!json.has(key)) json.add(key, standard.get(key));
            }
            return GSON.fromJson(json, GameConfig.class);
        }
        LegacyGameConfig old = GSON.fromJson(json, LegacyGameConfig.class);
        return new GameConfig(old.morningTicks(), old.freeDayTicks(), old.meetingPositioningTicks(),
            old.meetingTicks(), old.postNominationMinimumTicks(), old.voterTurnMinTicks(), old.voterTurnMaxTicks(),
            5, old.returnHomeTicks(), old.nightMinimumTicks(), 0, old.positionPullTicks(), old.pullStrength(),
            old.configuredExecutionSlots(), old.deadYesVoteLimit(), old.gameEndTicks(), old.nominationDelayTicks(),
            old.executionPositioningTicks(), old.executionIntervalTicks(), old.nightResolutionPromptTicks(),
            old.eventSplashTicks(), seconds(1), seconds(2), 3, 3, 1, seconds(5));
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
        return new WaitingConfig(null, WaitingRosterConfig.empty(), GameConfigOverrides.none());
    }

}
