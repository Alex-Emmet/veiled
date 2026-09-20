package net.methanium.veiled.server;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.config.ConfigStore;
import net.methanium.veiled.config.ConfigValidator;
import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.PresetRegistry;
import net.methanium.veiled.config.WaitingConfig;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.GameState;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterAllocator;
import net.methanium.veiled.map.MapManager;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.MapValidator;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class GameManager {
    private final MinecraftServer server;

    private final WaitingConfig waitingConfig;
    private final Set<UUID> registeredPlayers;
    private final java.util.Map<UUID, MinecraftPlayerSnapshot> pendingRestorations = new java.util.HashMap<>();

    private final MapManager maps;

    private GameState state =
        GameState.WAITING;

    private GameSession session;

    public GameManager(
        MinecraftServer server
    ) {
        this.server = server;

        this.waitingConfig =
            ConfigStore.loadWaitingConfig();

        this.registeredPlayers =
            new LinkedHashSet<>();

        this.maps =
            new MapManager();

        if (waitingConfig.mapId() != null
                && maps.get(waitingConfig.mapId()) != null) {
            maps.select(waitingConfig.mapId());
        }

        registerOnlinePlayers();
    }

    public void tick() {
        if (session != null) {
            session.tick(
                server.getTickCount()
            );
        }
    }

    public void startGame() {
        if (state != GameState.WAITING) {
            throw new IllegalStateException(
                "Game already running"
            );
        }

        validateStart();

        RoleRoster preparedRoster;
        long matchSeed = new java.util.SplittableRandom().nextLong();
        try {
            preparedRoster = new RosterAllocator().allocate(
                List.copyOf(registeredPlayers),
                PresetRegistry.get(waitingConfig.presetId()),
                List.of(),
                new java.util.Random(matchSeed));
        } catch (RuntimeException exception) {
            throw new GameStartException(List.of(exception.getMessage()));
        }

        session = GameSession.create(
                server,
                waitingConfig,
                PresetRegistry.get(waitingConfig.presetId()),
                List.copyOf(
                    registeredPlayers
                ),
                maps.selected(),
                preparedRoster,
                matchSeed
            );
        try {
            session.start();
            state = GameState.PLAYING;
        } catch (RuntimeException exception) {
            session.abort();
            session = null;
            throw exception;
        }
    }

    public void toggleHand(UUID playerId) {
        if (session == null) {
            return;
        }

        if (session.findPlayer(playerId) == null) {
            return;
        }

        session.toggleHand(playerId);
    }

    public GameState state() { return state; }
    public GameSession session() { return session; }
    public WaitingConfig waitingConfig() { return waitingConfig; }

    public void registerPlayer(UUID player) {
        requireWaiting();
        registeredPlayers.add(player);
    }

    public void unregisterPlayer(UUID player) {
        requireWaiting();
        registeredPlayers.remove(player);
    }

    public Set<UUID> registeredPlayers() {
        return Set.copyOf(registeredPlayers);
    }

    public int registerOnlinePlayers() {
        requireWaiting();
        int registered = 0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (registerIfPlayingMode(player)) registered++;
        }
        return registered;
    }

    public void selectMap(String id) {
        requireWaiting();
        maps.select(id);
        waitingConfig.setMapId(id);
        ConfigStore.saveWaitingConfig(waitingConfig);
    }

    public void selectPreset(String id) {
        requireWaiting();
        PresetRegistry.get(id);
        waitingConfig.setPresetId(id);
        ConfigStore.saveWaitingConfig(waitingConfig);
    }

    public void reloadConfig() {
        requireWaiting();
        WaitingConfig loaded = ConfigStore.loadWaitingConfig();
        if (loaded.mapId() == null || maps.get(loaded.mapId()) == null) {
            throw new IllegalArgumentException("Unknown configured map: " + loaded.mapId());
        }
        PresetRegistry.get(loaded.presetId());
        ConfigValidator.validate(loaded);
        maps.select(loaded.mapId());
        waitingConfig.setMapId(loaded.mapId());
        waitingConfig.setPresetId(loaded.presetId());
        waitingConfig.setGameConfig(loaded.gameConfig());
    }

    public void saveConfig() {
        requireWaiting();
        ConfigValidator.validate(waitingConfig);
        ConfigStore.saveWaitingConfig(waitingConfig);
    }

    public MapManager maps() { return maps; }

    public void gotoMap(UUID playerId, String id) {
        MapDefinition map = maps.get(id);
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (map == null) throw new IllegalArgumentException("Unknown map: " + id);
        if (player == null) throw new IllegalArgumentException("Player is offline");
        if (map.daySpawn() == null) throw new IllegalArgumentException("Map has no day spawn");
        var level = server.getLevel(net.minecraft.resources.ResourceKey.create(
            net.minecraft.core.registries.Registries.DIMENSION,
            net.minecraft.resources.Identifier.parse(map.daySpawn().levelId())));
        if (level == null) throw new IllegalArgumentException("Map level is not loaded");
        MinecraftPlayerAdapter.teleport(player, level, map.daySpawn());
    }

    public void ready(UUID playerId) {
        if (session != null) session.markReady(playerId);
    }

    public void nominate(UUID nominator, UUID nominee) {
        if (session != null) session.nominate(nominator, nominee);
    }

    public void selectAbility(UUID actor, UUID abilityInstance, AbilityTarget target) {
        if (session != null) session.selectAbility(actor, abilityInstance, target);
    }

    public void clearAbilitySelection(UUID actor, UUID abilityInstance) {
        if (session != null) session.clearAbilitySelection(actor, abilityInstance);
    }

    public void answerPrompt(UUID player, UUID prompt, AbilityTarget target) {
        if (session != null) session.answerPrompt(player, prompt, target);
    }

    public void killTinker(UUID playerId) {
        if (session == null) throw new GameRuleException("No active game");
        session.storyteller().killTinker(playerId);
    }

    public void resynchronize(UUID playerId) {
        if (session != null) session.synchronizePlayer(playerId);
    }

    public void finishSession(GameSession finished) {
        if (session != finished) return;
        pendingRestorations.putAll(finished.minecraftSnapshots());
        finished.abort();
        session = null;
        state = GameState.WAITING;
    }

    public List<String> startErrors() {
        List<String> errors = new ArrayList<>();
        try {
            ConfigValidator.validate(waitingConfig);
        } catch (IllegalArgumentException exception) {
            errors.addAll(List.of(exception.getMessage().split("\\n")));
        }
        MapDefinition map = waitingConfig.mapId() == null ? null : maps.get(waitingConfig.mapId());
        if (map == null) errors.add("No map selected.");
        else if (maps.selected() != map) errors.add("Selected map does not match configured map '"
            + waitingConfig.mapId() + "'.");

        ArchetypePreset preset = null;
        if (waitingConfig.presetId() == null) {
            errors.add("No role preset selected.");
        } else {
            try {
                preset = PresetRegistry.get(waitingConfig.presetId());
            } catch (IllegalArgumentException exception) {
                errors.add(exception.getMessage());
            }
        }

        if (preset != null && !preset.supports(registeredPlayers.size())) {
            errors.add("Preset does not support " + registeredPlayers.size() + " players.");
        }
        if (preset != null && preset.supports(registeredPlayers.size())
                && preset.countsFor(registeredPlayers.size()).total() != registeredPlayers.size()) {
            errors.add("Preset role count does not match registered players.");
        }
        if (map != null) {
            errors.addAll(new MapValidator().validateMatch(server,
                map,
                registeredPlayers.size(),
                waitingConfig.gameConfig()
            ));
        }
        for (UUID playerId : registeredPlayers) {
            if (server.getPlayerList().getPlayer(playerId) == null) {
                errors.add("Registered player " + playerId + " is offline.");
            }
        }
        return List.copyOf(errors);
    }

    private void validateStart() {
        List<String> errors = startErrors();
        if (!errors.isEmpty()) throw new GameStartException(errors);
    }

    private void requireWaiting() {
        if (state != GameState.WAITING) {
            throw new IllegalStateException("Cannot change waiting-room configuration while playing");
        }
    }

    public void stopGame() {
        if (session != null) {
            pendingRestorations.putAll(session.minecraftSnapshots());
            session.abort();
        }

        session = null;
        state = GameState.WAITING;
    }

    public void onConnect(
        ServerPlayer player
    ) {
        if (session == null) {
            if (state == GameState.WAITING) {
                MinecraftPlayerSnapshot snapshot = pendingRestorations.remove(player.getUUID());
                if (snapshot != null) snapshot.restore(player);
                else MinecraftPlayerAdapter.clearVeiledControlItems(player);
                registerIfPlayingMode(player);
            }
            return;
        }

        GamePlayer gamePlayer =
            session.findPlayer(
                player.getUUID()
            );

        if (gamePlayer == null) {
            return;
        }

        gamePlayer.setConnected(true);

        player.setGameMode(
            GameType.ADVENTURE
        );

        session.restoreMinecraftState(
            player
        );
    }

    private boolean registerIfPlayingMode(ServerPlayer player) {
        if (player.gameMode() == GameType.SURVIVAL
                || player.gameMode() == GameType.ADVENTURE) {
            return registeredPlayers.add(player.getUUID());
        }
        return false;
    }

    public void onDisconnect(
        ServerPlayer player
    ) {
        if (session == null) {
            return;
        }

        GamePlayer gamePlayer =
            session.findPlayer(
                player.getUUID()
            );

        if (gamePlayer != null) {
            gamePlayer.setConnected(false);
        }
    }
}
