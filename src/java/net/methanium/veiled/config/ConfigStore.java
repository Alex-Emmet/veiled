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

public final class ConfigStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path DIRECTORY = FabricLoader.getInstance().getConfigDir().resolve("veiled");
    private static final Path WAITING = DIRECTORY.resolve("waiting.json");
    private final Path waiting;

    public ConfigStore(Path waiting) { this.waiting = java.util.Objects.requireNonNull(waiting); }
    public static ConfigStore defaultStore() { return new ConfigStore(WAITING); }
    public boolean waitingExists() { return Files.isRegularFile(waiting); }
    public WaitingConfig loadWaiting() { return loadWaitingConfig(waiting); }
    public void saveWaiting(WaitingConfig config) { saveWaitingConfig(waiting, config); }

    private record LegacyGameConfig(long morningTicks, long freeDayTicks, long meetingPositioningTicks,
            long meetingTicks, long postNominationMinimumTicks, long voterTurnMinTicks, long voterTurnMaxTicks,
            long returnHomeTicks, long nightMinimumTicks, long positionGraceTicks,
            int configuredExecutionSlots, int deadYesVoteLimit, long gameEndTicks,
            long nominationDelayTicks, long executionPositioningTicks, long executionIntervalTicks,
            long nightResolutionPromptTicks, long eventSplashTicks) {}

    public static net.methanium.veiled.navigation.NavigationSettings loadNavigationSettings() {
        Path path = DIRECTORY.resolve("navigation.json");
        try {
            Files.createDirectories(DIRECTORY);
            if (!Files.exists(path)) {
                var defaults = net.methanium.veiled.navigation.NavigationSettings.defaults();
                Files.writeString(path, GSON.toJson(defaults), StandardCharsets.UTF_8);
                return defaults;
            }
            return java.util.Objects.requireNonNull(GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8),
                net.methanium.veiled.navigation.NavigationSettings.class));
        } catch (IOException | RuntimeException exception) {
            throw new IllegalStateException("Unable to load navigation settings", exception);
        }
    }

    public static boolean waitingConfigExists() { return Files.isRegularFile(WAITING); }

    public static WaitingConfig loadWaitingConfig() {
        return loadWaitingConfig(WAITING);
    }

    private static WaitingConfig loadWaitingConfig(Path waiting) {
        try {
            Files.createDirectories(waiting.getParent());
            if (!Files.exists(waiting)) {
                return createDefaults();
            }
            var json = JsonParser.parseString(
                Files.readString(waiting, StandardCharsets.UTF_8)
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
            if (json.has("roster") && json.get("roster").isJsonObject()) {
                var roster = json.getAsJsonObject("roster");
                if (!roster.has("automaticallyAdapt")) roster.addProperty("automaticallyAdapt",
                    roster.has("sourcePresetId") && !roster.get("sourcePresetId").isJsonNull());
            }
            if (json.has("gameConfig") && !json.has("gameOverrides")) {
                GameConfig old = migrateLegacyGameConfig(json.getAsJsonObject("gameConfig"));
                WaitingConfig migrated = new WaitingConfig(
                    json.has("mapId") ? json.get("mapId").getAsString() : null,
                    WaitingRosterConfig.empty(),
                    GameConfigOverrides.all(old));
                ConfigValidator.validate(migrated);
                saveWaitingConfig(waiting, migrated);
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
        GameConfigBuilder b = GameConfigBuilder.from(GameConfigs.standard());
        b.morningTicks = old.morningTicks();
        b.freeDayTicks = old.freeDayTicks();
        b.meetingPositioningTicks = old.meetingPositioningTicks();
        b.meetingTicks = old.meetingTicks();
        b.postNominationMinimumTicks = old.postNominationMinimumTicks();
        b.voterTurnMinTicks = old.voterTurnMinTicks();
        b.voterTurnMaxTicks = old.voterTurnMaxTicks();
        b.voterTurnStepTicks = 5;
        b.returnHomeTicks = old.returnHomeTicks();
        b.nightMinimumTicks = old.nightMinimumTicks();
        b.positionCorrectionGraceTicks = 0;
        b.configuredExecutionSlots = old.configuredExecutionSlots();
        b.deadYesVoteLimit = old.deadYesVoteLimit();
        b.gameEndTicks = old.gameEndTicks();
        b.nominationDelayTicks = old.nominationDelayTicks();
        b.executionPositioningTicks = old.executionPositioningTicks();
        b.executionIntervalTicks = old.executionIntervalTicks();
        b.triggeredPromptTimeoutTicks = old.nightResolutionPromptTicks();
        b.eventSplashTicks = old.eventSplashTicks();
        return b.build();
    }

    public static void saveWaitingConfig(WaitingConfig config) {
        saveWaitingConfig(WAITING, config);
    }

    private static void saveWaitingConfig(Path waiting, WaitingConfig config) {
        ConfigValidator.validate(config);
        try {
            Files.createDirectories(waiting.getParent());
            Path temporary = waiting.resolveSibling(waiting.getFileName() + ".tmp");
            Files.writeString(temporary, GSON.toJson(config), StandardCharsets.UTF_8);
            try {
                Files.move(temporary, waiting, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, waiting, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to save Veiled configuration", exception);
        }
    }

    private static WaitingConfig createDefaults() {
        return new WaitingConfig(null, WaitingRosterConfig.empty(), GameConfigOverrides.none());
    }

}
