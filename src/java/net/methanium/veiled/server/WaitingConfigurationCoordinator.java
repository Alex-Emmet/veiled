package net.methanium.veiled.server;

import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.config.RosterPreset;
import net.methanium.veiled.config.WaitingRosterConfig;
import net.methanium.veiled.config.ConfigStore;
import net.methanium.veiled.config.ConfigValidator;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.GameConfigOverrides;
import net.methanium.veiled.config.GameConfigOverridesEditor;
import net.methanium.veiled.config.GameConfigResolver;
import net.methanium.veiled.config.GameConfigValidator;
import net.methanium.veiled.config.GameSettingKey;
import net.methanium.veiled.config.WaitingConfig;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RosterConfigurationValidator;
import net.methanium.veiled.network.payload.RolePoolOperation;
import net.methanium.veiled.map.MapDefinition;
import net.minecraft.server.level.ServerPlayer;


final class WaitingConfigurationCoordinator {
    private final GameManager manager;
    WaitingConfig waitingConfig;
    private final Map<ValidationKey, RosterConfigurationValidator.Result> validationCache = new HashMap<>();
    private long roleSetupRevision;
    private net.methanium.veiled.network.view.BookReferenceView cachedBookReference;
    private long gameSettingsRevision;
    private boolean roleSetupDirty;
    private record ValidationKey(RosterCounts counts, int playerCount, List<String> roleIds) {}

    WaitingConfigurationCoordinator(GameManager manager) { this.manager = manager; }

    void flushRoleSetupChanges() {
        if (!roleSetupDirty || !manager.isWaitingOperational()) return;
        roleSetupDirty = false;
        roleSetupRevision++;
        validationCache.clear();
        publishRoleSetup();
    }

    void setRoleEnabled(String roleId, boolean enabled) {
        manager.requireWaiting();
        commitRoster(manager.rosterEditor.setRoleEnabled(waitingConfig.roster(), roleId, enabled));
    }

    void setRosterCounts(RosterCounts counts) {
        manager.requireWaiting();
        commitRoster(manager.rosterEditor.setCounts(waitingConfig.roster(), counts));
    }

    void applyRolePoolOperation(RolePoolOperation operation) {
        manager.requireWaiting();
        WaitingRosterConfig next = switch (operation) {
            case ENABLE_ALL -> manager.rosterEditor.enableAll(waitingConfig.roster());
            case DISABLE_ALL -> manager.rosterEditor.disableAll(waitingConfig.roster());
        };
        commitRoster(next);
    }

    void commitRoster(WaitingRosterConfig roster) {
        WaitingConfig candidate = waitingConfig.withRoster(roster);
        ConfigStore.saveWaitingConfig(candidate);
        waitingConfig = candidate;
        roleSetupRevision++;
        validationCache.clear();
        publishRoleSetup();
        publishBookReference();
    }

    RosterConfigurationValidator.Result validateRosterConfiguration(RosterConfiguration configuration, int playerCount) {
        ValidationKey key = new ValidationKey(configuration.publicCounts(), playerCount,
            configuration.possibleRoleIds().stream().sorted().toList());
        return validationCache.computeIfAbsent(key,
            ignored -> manager.rosterConfigurationValidator.validate(configuration, playerCount));
    }

    net.methanium.veiled.network.view.RosterSetupView rosterSetupView() {
        manager.requireWaiting();
        RosterConfiguration configuration = waitingConfig.roster().configuration();
        java.util.Set<String> selectedRoles = configuration.possibleRoleIds();
        int playerCount = manager.connections.waitingParticipants().size();
        var validation = validateRosterConfiguration(configuration, playerCount);
        List<net.methanium.veiled.network.view.RoleSetupIssueView> issues = validation.issues().stream()
            .map(issue -> new net.methanium.veiled.network.view.RoleSetupIssueView(
                net.methanium.veiled.network.view.RoleSetupIssueSeverity.ERROR, issue.code(), issue.arguments()))
            .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        List<net.methanium.veiled.network.view.RoleSetupArchetypeView> summaries = new ArrayList<>();
        for (var archetype : net.methanium.veiled.game.role.RoleArchetype.values()) {
            int candidates = (int) selectedRoles.stream().map(manager.content::role)
                .filter(role -> role.archetype() == archetype).count();
            summaries.add(new net.methanium.veiled.network.view.RoleSetupArchetypeView(
                archetype.name(), configuration.publicCounts().get(archetype), candidates));
        }
        List<net.methanium.veiled.network.view.RoleSetupEntryView> roles = manager.content.allRoles().stream()
            .sorted(java.util.Comparator.comparing(net.methanium.veiled.game.role.RoleDefinition::archetype)
                .thenComparing(net.methanium.veiled.game.role.RoleDefinition::id))
            .map(role -> new net.methanium.veiled.network.view.RoleSetupEntryView(
                net.methanium.veiled.network.RoleViewProjector.project(role),
                selectedRoles.contains(role.id()), validation.impossibleRoles().contains(role.id()),
                validation.guaranteedRoles().contains(role.id())))
            .toList();
        List<net.methanium.veiled.network.view.RosterPresetOptionView> presets = manager.content.presets().values().stream()
            .sorted(java.util.Comparator.comparing(RosterPreset::id))
            .map(preset -> new net.methanium.veiled.network.view.RosterPresetOptionView(
                preset.id(), preset.supports(playerCount))).toList();
        return new net.methanium.veiled.network.view.RosterSetupView(roleSetupRevision,
            waitingConfig.roster().sourcePresetId(), playerCount, presets, summaries, roles, issues);
    }

    java.util.Set<String> configuredRoleIds() { return waitingConfig.roster().configuration().possibleRoleIds(); }

    void publishRoleSetup() {
        var payload = new net.methanium.veiled.network.payload.RosterSetupPayload(rosterSetupView(), false);
        for (ServerPlayer player : manager.server.getPlayerList().getPlayers()) {
            if (VeiledPermissions.canAdminister(player.createCommandSourceStack())) {
                ServerPlayNetworking.send(player, payload);
            }
        }
    }

    net.methanium.veiled.network.view.BookReferenceView bookReferenceView() {
        GameSession active = manager.session();
        var configuration = active == null ? waitingConfig.roster().configuration() : active.rosterConfiguration();
        if (cachedBookReference == null) {
            cachedBookReference = net.methanium.veiled.network.BookReferenceProjector.project(0, manager.content, configuration);
        } else {
            var counts = configuration.publicCounts();
            var roster = new net.methanium.veiled.network.view.RosterConfigurationView(
                counts.villagers(), counts.burdeners(), counts.accomplices(), counts.instigators());
            var available = configuration.possibleRoleIds().stream().sorted().toList();
            if (!roster.equals(cachedBookReference.baseRoster()) || !available.equals(cachedBookReference.availableRoleIds())) {
                cachedBookReference = net.methanium.veiled.network.BookReferenceProjector.project(
                    cachedBookReference.revision() + 1, manager.content, configuration);
            }
        }
        return cachedBookReference;
    }

    void publishBookReference() {
        var previous = cachedBookReference;
        var reference = bookReferenceView();
        if (reference == previous) return;
        var payload = new net.methanium.veiled.network.payload.BookReferencePayload(reference);
        for (ServerPlayer player : manager.server.getPlayerList().getPlayers()) ServerPlayNetworking.send(player, payload);
    }

    void publishBookReference(ServerPlayer player) {
        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.BookReferencePayload(bookReferenceView()));
    }

    WaitingConfig waitingConfig() { return waitingConfig; }

    void selectMap(String id) {
        manager.requireWaiting();
        if (manager.mapAdmin.hasActiveSessionFor(id)) throw new VeiledOperationException("Cannot select a map while it is being edited.");
        MapDefinition map = manager.maps.require(id);
        resolveGameConfig(map, waitingConfig.gameOverrides());
        WaitingConfig candidate = waitingConfig.withMapId(id);
        ConfigStore.saveWaitingConfig(candidate);
        waitingConfig = candidate;
        gameSettingsChanged();
    }

    void applyPreset(String id, int targetPlayerCount) {
        manager.requireWaiting();
        try {
            commitRoster(manager.rosterEditor.applyPreset(id, targetPlayerCount));
        } catch (IllegalArgumentException failure) {
            throw new VeiledOperationException(failure.getMessage());
        }
    }

    void applyPreset(String id) { applyPreset(id, manager.connections.waitingParticipants().size()); }

    void reloadConfig() {
        manager.requireWaiting();
        WaitingConfig loaded = ConfigStore.loadWaitingConfig();
        validateWaitingConfiguration(loaded);
        waitingConfig = loaded;
        gameSettingsChanged();
        roleSetupRevision++;
        validationCache.clear();
        publishRoleSetup();
        publishBookReference();
    }

    void saveConfig() {
        manager.requireWaiting();
        validateWaitingConfiguration(waitingConfig);
        ConfigStore.saveWaitingConfig(waitingConfig);
    }

    boolean hasRolesToEnable() {
        return manager.content.roles().keySet().stream().anyMatch(role -> !configuredRoleIds().contains(role));
    }

    boolean hasRolesToDisable() {
        return !configuredRoleIds().isEmpty();
    }

    boolean hasGameOverrides() {
        var overrides = waitingConfig.gameOverrides();
        return java.util.Arrays.stream(net.methanium.veiled.config.GameSettingKey.values())
            .anyMatch(key -> key.overrideValue(overrides) != null);
    }

    net.methanium.veiled.world.WorldState mapWorldState(MapDefinition map) {
        if (net.methanium.veiled.map.MapDefinitionMigration.isLegacyWorldReference(map)) {
            return net.methanium.veiled.world.WorldState.UNAVAILABLE;
        }
        return manager.worldHost.templateState(map);
    }

    net.methanium.veiled.map.MapCompatibilityReport analyzeMap(MapDefinition map, int playerCount) {
        return analyzeMap(map, playerCount, mapWorldState(map));
    }

    net.methanium.veiled.map.MapCompatibilityReport analyzeMap(
            MapDefinition map, int playerCount, net.methanium.veiled.world.WorldState state) {
        GameConfig config = resolveGameConfig(map, waitingConfig.gameOverrides());
        return manager.maps.analyzeCompatibility(map, playerCount, config, state);
    }

    GameConfig effectiveGameConfig() {
        if (waitingConfig.mapId() == null) throw new IllegalStateException("No map selected");
        return resolveGameConfig(manager.maps.require(waitingConfig.mapId()), waitingConfig.gameOverrides());
    }

    net.methanium.veiled.network.view.GameSettingsView gameSettingsView() {
        MapDefinition map = manager.maps.require(waitingConfig.mapId());
        GameConfig defaults = map.gameDefaults();
        GameConfigOverrides overrides = waitingConfig.gameOverrides();
        GameConfig effective = GameConfigResolver.resolve(defaults, overrides);
        List<net.methanium.veiled.network.view.GameSettingEntryView> entries =
            java.util.Arrays.stream(GameSettingKey.values()).map(key -> {
                Object override = key.overrideValue(overrides);
                return new net.methanium.veiled.network.view.GameSettingEntryView(key.id(),
                    key.format(key.value(defaults)), override == null ? null : key.format(override),
                    key.format(key.value(effective)), key.type().name(),
                    key.inputValue(override != null ? override : key.value(effective)));
            }).toList();
        return new net.methanium.veiled.network.view.GameSettingsView(gameSettingsRevision, map.id(), entries,
            GameConfigValidator.issues(effective).stream()
                .map(net.methanium.veiled.config.ConfigValidationIssue::code).toList());
    }

    void gameSettingsChanged() {
        gameSettingsRevision++;
        var payload = new net.methanium.veiled.network.payload.GameSettingsPayload(gameSettingsView(), false);
        for (ServerPlayer player : manager.server.getPlayerList().getPlayers()) {
            if (VeiledPermissions.canAdminister(player.createCommandSourceStack())) ServerPlayNetworking.send(player, payload);
        }
    }

    GameConfig resolveGameConfig(MapDefinition map, GameConfigOverrides overrides) {
        GameConfig config = GameConfigResolver.resolve(map.gameDefaults(), overrides);
        GameConfigValidator.validate(config);
        return config;
    }

    void requireSelectedMapDefaultsStable() {
        String mapId = waitingConfig.mapId();
        if (mapId != null && manager.mapAdmin.hasActiveSessionFor(mapId)) {
            throw new VeiledOperationException("Finish or cancel editing the selected map before changing game overrides.");
        }
    }

    void validateWaitingConfiguration(WaitingConfig candidate) {
        ConfigValidator.validate(candidate);
        if (candidate.mapId() != null) {
            MapDefinition map = manager.maps.require(candidate.mapId());
            resolveGameConfig(map, candidate.gameOverrides());
        }
        for (String roleId : candidate.roster().configuration().possibleRoleIds()) manager.content.role(roleId);
    }

    void setGameOverride(GameSettingKey key, String raw) {
        applyGameOverrideChanges(List.of(new net.methanium.veiled.config.GameSettingOverrideChange.Set(key, raw)));
    }

    void applyGameOverrideChanges(List<net.methanium.veiled.config.GameSettingOverrideChange> changes) {
        manager.requireWaiting();
        requireSelectedMapDefaultsStable();
        GameConfigOverrides next = GameConfigOverridesEditor.apply(waitingConfig.gameOverrides(), changes);
        resolveGameConfig(manager.maps.require(waitingConfig.mapId()), next);
        WaitingConfig candidate = waitingConfig.withGameOverrides(next);
        ConfigStore.saveWaitingConfig(candidate);
        waitingConfig = candidate;
        gameSettingsChanged();
    }

    void clearGameOverride(GameSettingKey key) {
        applyGameOverrideChanges(List.of(new net.methanium.veiled.config.GameSettingOverrideChange.Clear(key)));
    }

    void clearGameOverrides() {
        manager.requireWaiting();
        requireSelectedMapDefaultsStable();
        GameConfigOverrides next = GameConfigOverrides.none();
        resolveGameConfig(manager.maps.require(waitingConfig.mapId()), next);
        WaitingConfig candidate = waitingConfig.withGameOverrides(next);
        ConfigStore.saveWaitingConfig(candidate);
        waitingConfig = candidate;
        gameSettingsChanged();
    }

    void markRoleSetupDirty() {
        if (manager.session() == null) roleSetupDirty = true;
    }
}
