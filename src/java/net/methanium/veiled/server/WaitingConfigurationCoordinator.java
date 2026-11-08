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
import net.methanium.veiled.game.RoleRuleValues;
import net.methanium.veiled.game.MatchParameters;
import net.methanium.veiled.game.role.synergy.RoleSynergyIssue;
import net.methanium.veiled.game.role.synergy.RoleSynergyKind;
import net.methanium.veiled.network.view.PublicRoleRuleView;
import net.methanium.veiled.network.view.PublicRuleArgumentView;
import net.methanium.veiled.network.payload.setup.RolePoolOperation;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.MatchSetupView;
import net.methanium.veiled.network.view.MatchSetupIssueView;
import net.methanium.veiled.network.view.MatchSetupMapView;
import net.methanium.veiled.network.view.MatchSetupRosterView;
import net.minecraft.server.level.ServerPlayer;


final class WaitingConfigurationCoordinator {
    private final GameManager manager;
    WaitingConfig waitingConfig;
    private final Map<SynergyKey, List<RoleSynergyIssue>> synergyCache = new java.util.LinkedHashMap<>(16, .75f, true);
    private long roleSetupRevision;
    private net.methanium.veiled.network.view.BookReferenceView cachedBookReference;
    private record BookInputs(RosterConfiguration configuration, Set<String> setupGuaranteed, List<PublicRoleRuleView> rules) {}
    private BookInputs cachedBookInputs;
    private record RoleSetupInputs(WaitingRosterConfig roster, int playerCount, RoleRuleValues rules, List<RoleSynergyIssue> synergy) {}
    private RoleSetupInputs cachedRoleSetupInputs;
    private net.methanium.veiled.network.view.RosterSetupView cachedRoleSetup;
    private net.methanium.veiled.network.view.RosterSetupView publishedRoleSetup;
    private long gameSettingsRevision;
    private long matchSetupRevision;
    private MatchSetupView cachedMatchSetup;
    private MatchSetupView publishedMatchSetup;
    private List<GameManager.WaitingPlayerStatus> previousParticipants = List.of();
    private int previousParticipantCount = -1;
    private boolean roleSetupDirty;
    private record SynergyKey(RosterConfiguration configuration, int playerCount, RoleRuleValues rules) {}
    private record CompatibilityKey(MapDefinition map, int playerCount, GameConfig config,
            net.methanium.veiled.world.WorldState state) {}
    private record CachedCompatibility(CompatibilityKey key, net.methanium.veiled.map.MapCompatibilityReport report) {}
    private final Map<String, CachedCompatibility> compatibilityCache = new HashMap<>();

    WaitingConfigurationCoordinator(GameManager manager) { this.manager = manager; }

    void flushRoleSetupChanges() {
        if (!manager.isWaitingOperational()) return;
        long revisionBefore = roleSetupRevision;
        var participants = manager.waitingPlayerStatuses();
        if (!participants.equals(previousParticipants)) {
            previousParticipants = participants;
            publishLobbyPresence();
            int count = (int) participants.stream().filter(GameManager.WaitingPlayerStatus::included).count();
            onParticipantCountChanged(previousParticipantCount, count);
            previousParticipantCount = count;
            roleSetupDirty = true;
        }
        if (!roleSetupDirty || !manager.isWaitingOperational()) return;
        roleSetupDirty = false;
        // Automatic preset adaptation may already have published the complete update.
        if (roleSetupRevision == revisionBefore) gameSettingsChanged();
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
        if (roster.equals(waitingConfig.roster())) return;
        WaitingConfig candidate = waitingConfig.withRoster(roster);
        ConfigStore.saveWaitingConfig(candidate);
        waitingConfig = candidate;
        gameSettingsChanged();
    }

    RosterConfigurationValidator.Result validateRosterConfiguration(RosterConfiguration configuration, int playerCount) {
        return manager.rosterConfigurationValidator.validate(configuration, playerCount);
    }

    int minimumHitmanEligibleSlots(RosterConfiguration configuration, int playerCount) {
        return manager.rosterConfigurationValidator.minimumVillagerBurdenerSlots(configuration, playerCount);
    }

    List<RoleSynergyIssue> roleSynergyIssues(RosterConfiguration configuration, int playerCount) {
        if (!validateRosterConfiguration(configuration, playerCount).valid()) return List.of();
        var key = new SynergyKey(configuration, playerCount, lobbyRoleRules(configuration));
        return cachedSynergyIssues(configuration, playerCount, key);
    }

    private RoleRuleValues lobbyRoleRules(RosterConfiguration configuration) {
        RoleRuleValues rules = null;
        if (waitingConfig.mapId() != null) {
            var map = manager.maps.get(waitingConfig.mapId());
            if (map != null && map.kind() == net.methanium.veiled.map.MapKind.MATCH) {
                var effective = GameConfigResolver.resolve(map.gameDefaults(), waitingConfig.gameOverrides());
                if (GameConfigValidator.issues(effective).isEmpty())
                    rules = MatchParameters.resolveRoleRules(effective, configuration);
            }
        }
        return rules;
    }

    private List<RoleSynergyIssue> cachedSynergyIssues(RosterConfiguration configuration, int playerCount, SynergyKey key) {
        var previous = synergyCache.get(key);
        if (previous != null) return previous;
        var result = manager.roleSynergyValidator.analyze(configuration, playerCount, key.rules());
        if (synergyCache.size() == 32) synergyCache.remove(synergyCache.keySet().iterator().next());
        synergyCache.put(key, result);
        return result;
    }

    net.methanium.veiled.network.view.RosterSetupView rosterSetupView() {
        manager.requireWaiting();
        RosterConfiguration configuration = waitingConfig.roster().configuration();
        java.util.Set<String> selectedRoles = configuration.possibleRoleIds();
        int playerCount = manager.connections.waitingParticipants().size();
        var synergy = roleSynergyIssues(configuration, playerCount);
        var inputs = new RoleSetupInputs(waitingConfig.roster(), playerCount, lobbyRoleRules(configuration), synergy);
        if (inputs.equals(cachedRoleSetupInputs)) return cachedRoleSetup;
        var validation = validateRosterConfiguration(configuration, playerCount);
        List<net.methanium.veiled.network.view.RoleSetupIssueView> issues = validation.issues().stream()
            .map(issue -> new net.methanium.veiled.network.view.RoleSetupIssueView(
                net.methanium.veiled.network.view.RoleSetupIssueSeverity.ERROR, issue.code(), issue.arguments()))
            .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        synergy.forEach(warning -> issues.add(
            new net.methanium.veiled.network.view.RoleSetupIssueView(
                net.methanium.veiled.network.view.RoleSetupIssueSeverity.WARNING, warning.code(), warning.arguments())));
        issues.sort(java.util.Comparator.comparing((net.methanium.veiled.network.view.RoleSetupIssueView issue) ->
            issue.severity() != net.methanium.veiled.network.view.RoleSetupIssueSeverity.ERROR)
            .thenComparing(net.methanium.veiled.network.view.RoleSetupIssueView::code));
        List<net.methanium.veiled.network.view.RoleSetupArchetypeView> summaries = new ArrayList<>();
        for (var archetype : net.methanium.veiled.game.role.RoleArchetype.values()) {
            int candidates = (int) selectedRoles.stream().map(manager.content.roles()::get)
                .filter(role -> role != null && role.archetype() == archetype).count();
            summaries.add(new net.methanium.veiled.network.view.RoleSetupArchetypeView(
                archetype.name(), configuration.publicCounts().get(archetype), candidates));
        }
        List<net.methanium.veiled.network.view.RoleSetupEntryView> roles = manager.content.allRoles().stream()
            .filter(role -> !role.id().equals("goon_burdener"))
            .sorted(java.util.Comparator.comparing(net.methanium.veiled.game.role.RoleDefinition::archetype)
                .thenComparing(net.methanium.veiled.game.role.RoleDefinition::id))
            .map(role -> {
                var variants = role.id().equals("goon") ? net.methanium.veiled.game.role.RoleFamilies.GOON : java.util.Set.of(role.id());
                return new net.methanium.veiled.network.view.RoleSetupEntryView(
                    net.methanium.veiled.network.RoleViewProjector.project(role),
                    variants.stream().anyMatch(selectedRoles::contains),
                    variants.stream().allMatch(validation.impossibleRoles()::contains),
                    variants.stream().anyMatch(validation.guaranteedRoles()::contains));
            })
            .toList();
        List<net.methanium.veiled.network.view.RosterPresetOptionView> presets = manager.content.presets().values().stream()
            .sorted(java.util.Comparator.comparing(RosterPreset::id))
            .map(preset -> new net.methanium.veiled.network.view.RosterPresetOptionView(
                preset.id(), preset.supports(playerCount), preset.countsByPlayerCount().keySet().stream().sorted().toList())).toList();
        cachedRoleSetupInputs = inputs;
        cachedRoleSetup = new net.methanium.veiled.network.view.RosterSetupView(++roleSetupRevision,
            waitingConfig.roster().sourcePresetId(), playerCount, presets, summaries, roles, issues);
        return cachedRoleSetup;
    }

    java.util.Set<String> configuredRoleIds() { return waitingConfig.roster().configuration().possibleRoleIds(); }

    void publishRoleSetup() {
        var view = rosterSetupView();
        if (view == publishedRoleSetup) return;
        publishedRoleSetup = view;
        var payload = new net.methanium.veiled.network.payload.setup.RosterSetupPayload(view, false);
        for (ServerPlayer player : manager.server.getPlayerList().getPlayers()) {
            if (VeiledPermissions.canAdminister(player.createCommandSourceStack())) {
                ServerPlayNetworking.send(player, payload);
            }
        }
    }

    net.methanium.veiled.network.view.BookReferenceView bookReferenceView() {
        GameSession active = manager.session();
        var configuration = active == null ? waitingConfig.roster().configuration() : active.rosterConfiguration();
        var setupGuaranteed = active == null ? java.util.Set.<String>of()
            : java.util.Set.copyOf(active.setupPlan().publicHitmanContractRoleIds());
        var baseRules = active == null
            ? lobbyPublicRoleRules(configuration)
            : net.methanium.veiled.game.core.CoreRolePublicRules.resolve(active.matchParameters().roleRules());
        int playerCount = active == null ? manager.connections.waitingParticipants().size()
            : configuration.publicCounts().total();
        var issues = active == null ? roleSynergyIssues(configuration, playerCount)
            : cachedSynergyIssues(configuration, playerCount, new SynergyKey(
                configuration, playerCount, active.matchParameters().roleRules()));
        var publicRules = addPublicInteractions(baseRules, issues);
        var inputs = new BookInputs(configuration, setupGuaranteed, publicRules);
        if (inputs.equals(cachedBookInputs)) return cachedBookReference;
        cachedBookReference = net.methanium.veiled.network.BookReferenceProjector.project(
            cachedBookReference == null ? 0 : cachedBookReference.revision() + 1,
            manager.content, configuration, setupGuaranteed, publicRules, manager.rosterAnalysis);
        cachedBookInputs = inputs;
        return cachedBookReference;
    }

    static List<PublicRoleRuleView> addPublicInteractions(List<PublicRoleRuleView> base, List<RoleSynergyIssue> issues) {
        if (issues.stream().noneMatch(issue -> issue.mechanicId().equals("hunter_snitch")
                && issue.kind() == RoleSynergyKind.INTERACTION_RISK)) return base;
        var result = new ArrayList<>(base);
        result.add(new PublicRoleRuleView("hunter", "hunter_snitch",
            List.of(PublicRuleArgumentView.role("snitch", "snitch"))));
        return List.copyOf(result);
    }

    private List<net.methanium.veiled.network.view.PublicRoleRuleView> lobbyPublicRoleRules(
            net.methanium.veiled.game.role.RosterConfiguration roster) {
        if (waitingConfig.mapId() == null) return List.of(unresolvedPublicRoleRule("map_unselected"));
        try {
            GameConfig effective = GameConfigResolver.resolve(manager.maps.require(waitingConfig.mapId()).gameDefaults(),
                waitingConfig.gameOverrides());
            GameConfigValidator.validate(effective);
            var values = net.methanium.veiled.game.MatchParameters.resolveRoleRules(effective, roster);
            return net.methanium.veiled.game.core.CoreRolePublicRules.resolve(values);
        } catch (IllegalArgumentException | IllegalStateException invalidConfiguration) {
            return List.of(unresolvedPublicRoleRule("configuration_invalid"));
        }
    }

    private static net.methanium.veiled.network.view.PublicRoleRuleView unresolvedPublicRoleRule(String ruleId) {
        return new net.methanium.veiled.network.view.PublicRoleRuleView("", ruleId, List.of());
    }

    void publishBookReference() {
        var previous = cachedBookReference;
        var reference = bookReferenceView();
        if (reference == previous) return;
        var payload = new net.methanium.veiled.network.payload.documents.BookReferencePayload(reference);
        for (ServerPlayer player : manager.server.getPlayerList().getPlayers()) ServerPlayNetworking.send(player, payload);
    }

    void publishBookReference(ServerPlayer player) {
        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.documents.BookReferencePayload(bookReferenceView()));
    }

    void publishLobbyPresence() {
        var payload = new net.methanium.veiled.network.payload.match.LobbyPresencePayload(manager.waitingPlayerCount());
        for (ServerPlayer player : manager.server.getPlayerList().getPlayers()) ServerPlayNetworking.send(player, payload);
    }

    WaitingConfig waitingConfig() { return waitingConfig; }

    void selectMap(String id) {
        selectMap(id, false);
    }

    void selectMap(String id, boolean clearOverrides) {
        manager.requireWaiting();
        if (manager.mapAdmin.hasActiveSessionFor(id)) throw VeiledOperationException.translated("error.veiled.map.select_blocked_while_editing");
        MapDefinition map = manager.maps.require(id);
        GameConfigOverrides next = clearOverrides ? GameConfigOverrides.none() : waitingConfig.gameOverrides();
        resolveGameConfig(map, next);
        WaitingConfig candidate = new WaitingConfig(id, waitingConfig.roster(), next);
        if (candidate.equals(waitingConfig)) return;
        ConfigStore.saveWaitingConfig(candidate);
        waitingConfig = candidate;
        gameSettingsChanged();
    }

    void applyPreset(String id, int targetPlayerCount) {
        manager.requireWaiting();
        try {
            commitRoster(manager.rosterEditor.applyPreset(id, targetPlayerCount));
        } catch (IllegalArgumentException failure) {
            throw VeiledOperationException.translated(
                "error.veiled.roster.preset_player_count_unsupported", id, targetPlayerCount);
        }
    }

    void applyPreset(String id) { applyPreset(id, manager.connections.waitingParticipants().size()); }

    void onParticipantCountChanged(int previousCount, int newCount) {
        if (previousCount == newCount) return;
        var roster = waitingConfig.roster();
        if (!roster.automaticallyAdapt() || roster.sourcePresetId() == null) return;
        var preset = manager.content.presets().get(roster.sourcePresetId());
        if (preset != null && preset.supports(newCount)) commitRoster(manager.rosterEditor.applyPreset(preset.id(), newCount));
    }

    void reloadConfig() {
        manager.requireWaiting();
        WaitingConfig loaded = ConfigStore.loadWaitingConfig();
        validateWaitingConfiguration(loaded);
        waitingConfig = loaded;
        gameSettingsChanged();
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
        return net.methanium.veiled.config.GameSettingCatalog.all().stream()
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
        return cachedCompatibility(map, playerCount, config, state);
    }

    private net.methanium.veiled.map.MapCompatibilityReport cachedCompatibility(MapDefinition map, int playerCount,
            GameConfig config, net.methanium.veiled.world.WorldState state) {
        var key = new CompatibilityKey(map, playerCount, config, state);
        var previous = compatibilityCache.get(map.id());
        if (previous != null && previous.key().equals(key)) return previous.report();
        var report = manager.maps.analyzeCompatibility(map, playerCount, config, state);
        compatibilityCache.put(map.id(), new CachedCompatibility(key, report));
        return report;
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
        List<net.methanium.veiled.config.ConfigValidationIssue> issues = new ArrayList<>();
        var gameConfigIssues = GameConfigValidator.issues(effective);
        issues.addAll(gameConfigIssues);
        issues.addAll(net.methanium.veiled.config.MatchGameConfigValidator.issues(
            effective, waitingConfig.roster().configuration(),
            manager.connections.waitingRosterSnapshot().participants().size()));
        boolean hasInvalidGameConfig = !gameConfigIssues.isEmpty();
        java.util.Map<String, Object> resolvedRoleValues = hasInvalidGameConfig
            ? java.util.Map.of()
            : resolvedRoleValues(effective);
        List<net.methanium.veiled.network.view.GameSettingEntryView> entries =
            net.methanium.veiled.config.GameSettingCatalog.all().stream().map(key -> {
                Object override = key.overrideValue(overrides);
                Object effectiveValue = resolvedRoleValues.getOrDefault(key.id(), key.configuredValue(effective));
                return new net.methanium.veiled.network.view.GameSettingEntryView(key.id(),
                    key.format(key.configuredValue(defaults)), override == null ? null : key.format(override),
                    key.format(effectiveValue), key.type().name(),
                    key.inputValue(override != null ? override : key.configuredValue(effective)),
                    key.inputValue(key.configuredValue(defaults)));
            }).toList();
        return new net.methanium.veiled.network.view.GameSettingsView(gameSettingsRevision, map.id(), entries,
            issues.stream().map(issue -> new net.methanium.veiled.network.view.GameConfigIssueView(
                issue.code(), issue.settingId(), issue.arguments())).toList());
    }

    void gameSettingsChanged() {
        publishRoleSetup();
        gameSettingsRevision++;
        String selectedId = waitingConfig.mapId();
        if (selectedId != null) {
            MapDefinition selected = manager.maps.get(selectedId);
            if (selected != null) {
                try {
                    var payload = new net.methanium.veiled.network.payload.setup.GameSettingsPayload(gameSettingsView(), false);
                    for (ServerPlayer player : manager.server.getPlayerList().getPlayers()) {
                        if (VeiledPermissions.canAdminister(player.createCommandSourceStack())) ServerPlayNetworking.send(player, payload);
                    }
                } catch (RuntimeException failure) {
                    net.methanium.veiled.Veiled.LOGGER.warn("Cannot publish settings for map '{}'", selectedId, failure);
                }
            }
        }
        publishBookReference();
        publishMatchSetup();
    }

    List<ValidationIssue> matchMapIssues(MapDefinition map, int playerCount) {
        if (map.kind() != net.methanium.veiled.map.MapKind.MATCH) {
            return List.of(new ValidationIssue(IssueSeverity.ERROR, "map.kind.match_required", "mapId"));
        }
        if (net.methanium.veiled.map.MapDefinitionMigration.isLegacyWorldReference(map)) {
            return List.of(new ValidationIssue(IssueSeverity.ERROR, "map.world.legacy", "worldTemplateId",
                List.of(map.id(), map.worldTemplateId())));
        }
        List<ValidationIssue> issues = new ArrayList<>();
        // Invalid effective values must be reported, rather than aborting projection of every map option.
        GameConfig effective = GameConfigResolver.resolve(map.gameDefaults(), waitingConfig.gameOverrides());
        issues.addAll(cachedCompatibility(map, playerCount, effective, mapWorldState(map)).validation().issues());
        if (!manager.worldHost.hasCompiledAcoustics(map)) issues.add(new ValidationIssue(
            IssueSeverity.ERROR, "map.acoustic.missing", "map", List.of(map.id(), Long.toString(map.artifactRevision()))));
        return List.copyOf(issues);
    }

    /*
     * Resolves automatic role rules (0 = derived from the roster) for settings display.
     */
    private java.util.Map<String, Object> resolvedRoleValues(GameConfig effective) {
        return net.methanium.veiled.game.MatchParameters.resolveRoleRules(effective,
            waitingConfig.roster().configuration()).values();
    }

    static MatchSetupIssueView projectIssue(ValidationIssue issue) {
        return new MatchSetupIssueView(issue.severity(), issue.code(), issue.path(), destination(issue), issue.arguments());
    }

    private static net.methanium.veiled.network.view.SetupIssueDestination destination(ValidationIssue issue) {
        var path = issue.path();
        if (path.equals("roster")) return net.methanium.veiled.network.view.SetupIssueDestination.ROLES;
        if (path.equals("players")) return net.methanium.veiled.network.view.SetupIssueDestination.PARTICIPANTS;
        if (path.equals("presetId")) return net.methanium.veiled.network.view.SetupIssueDestination.PRESET_SELECTION;
        if (path.equals("mapId") || issue.code().equals("map.capacity.players"))
            return net.methanium.veiled.network.view.SetupIssueDestination.MAP_SELECTION;
        if (path.equals("runtime")) return net.methanium.veiled.network.view.SetupIssueDestination.RUNTIME;
        if (net.methanium.veiled.config.GameSettingCatalog.all().stream().anyMatch(key -> key.id().equals(path)))
            return net.methanium.veiled.network.view.SetupIssueDestination.GAME_SETTING;
        if (issue.code().startsWith("map.")) return net.methanium.veiled.network.view.SetupIssueDestination.MAP_MAINTENANCE;
        return net.methanium.veiled.network.view.SetupIssueDestination.NONE;
    }

    MatchSetupView matchSetupView() {
        var candidate = buildMatchSetupView(matchSetupRevision);
        if (candidate.equals(cachedMatchSetup)) return cachedMatchSetup;
        cachedMatchSetup = candidate.withRevision(++matchSetupRevision);
        return cachedMatchSetup;
    }

    private MatchSetupView buildMatchSetupView(long revision) {
        compatibilityCache.keySet().removeIf(id -> manager.maps.get(id) == null);
        int playerCount = manager.connections.waitingParticipants().size();
        var roster = waitingConfig.roster().configuration();
        var counts = roster.publicCounts();
        var summary = new MatchSetupRosterView(waitingConfig.roster().sourcePresetId(), playerCount,
            counts.villagers(), counts.burdeners(), counts.accomplices(), counts.instigators(),
            roster.possibleRoleIds().size(), validateRosterConfiguration(roster, playerCount).issues().isEmpty());
        var maps = manager.maps.all().stream()
            .filter(map -> map.kind() == net.methanium.veiled.map.MapKind.MATCH)
            .sorted(java.util.Comparator.comparing(MapDefinition::displayName, String.CASE_INSENSITIVE_ORDER))
            .map(map -> {
                var issues = matchMapIssues(map, playerCount);
                return new MatchSetupMapView(map.id(), map.displayName(), map.playerSlots().size(),
                    map.executionPositions().size(), issues.stream().noneMatch(issue -> issue.severity() == IssueSeverity.ERROR),
                    issues.stream().map(WaitingConfigurationCoordinator::projectIssue).toList());
            }).toList();
        int total = 0, timing = 0, rules = 0, advanced = 0, role = 0;
        for (var key : net.methanium.veiled.config.GameSettingCatalog.all()) {
            if (key.overrideValue(waitingConfig.gameOverrides()) == null) continue;
            total++;
            switch (key.section()) {
                case TIMING -> timing++;
                case MATCH_RULES -> rules++;
                case MOVEMENT, PRESENTATION, PROMPTS, VOICE -> advanced++;
                case ROLE -> role++;
            }
        }
        var participants = manager.waitingPlayerStatuses().stream().map(player ->
            new net.methanium.veiled.network.view.LobbyParticipantView(player.playerId(), player.name(),
                player.state(), player.online(), player.included())).toList();
        var selectedMap = waitingConfig.mapId() == null ? null : manager.maps.get(waitingConfig.mapId());
        var defaultLocator = selectedMap == null ? net.methanium.veiled.config.LocatorBarMode.DOTS
            : selectedMap.gameDefaults().locatorBarMode();
        var locatorOverride = waitingConfig.gameOverrides().locatorBarMode();
        return new MatchSetupView(revision, summary, waitingConfig.mapId(), total, timing, rules, advanced, role, participants,
            maps, manager.startup.checkStart().issues().stream().map(WaitingConfigurationCoordinator::projectIssue).toList(),
            locatorOverride == null ? defaultLocator : locatorOverride, defaultLocator, locatorOverride != null);
    }

    void publishMatchSetup() {
        if (manager.session() != null) return;
        var view = matchSetupView();
        if (view == publishedMatchSetup) return;
        publishedMatchSetup = view;
        var payload = new net.methanium.veiled.network.payload.setup.MatchSetupPayload(view, false);
        for (ServerPlayer player : manager.server.getPlayerList().getPlayers()) {
            if (VeiledPermissions.canAdminister(player.createCommandSourceStack())) ServerPlayNetworking.send(player, payload);
        }
    }

    GameConfig resolveGameConfig(MapDefinition map, GameConfigOverrides overrides) {
        if (map.kind() != net.methanium.veiled.map.MapKind.MATCH) throw new IllegalArgumentException("Match map required");
        GameConfig config = GameConfigResolver.resolve(map.gameDefaults(), overrides);
        GameConfigValidator.validate(config);
        return config;
    }

    void requireSelectedMapDefaultsStable() {
        String mapId = waitingConfig.mapId();
        if (mapId != null && manager.mapAdmin.hasActiveSessionFor(mapId)) {
            throw VeiledOperationException.translated("error.veiled.map.finish_edit_before_overrides");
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

    void validatePersistedWaitingConfiguration(WaitingConfig candidate) {
        ConfigValidator.validate(candidate);
        for (String roleId : candidate.roster().configuration().possibleRoleIds()) manager.content.role(roleId);
        if (candidate.mapId() == null) return;
        MapDefinition map = manager.maps.get(candidate.mapId());
        if (map == null) {
            net.methanium.veiled.Veiled.LOGGER.warn(
                "Saved map selection '{}' is unavailable. The selection is being retained.", candidate.mapId());
            return;
        }
        try {
            resolveGameConfig(map, candidate.gameOverrides());
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn(
                "Selected map '{}' has invalid settings. The selection is being retained.", candidate.mapId(), failure);
        }
    }

    void setGameOverride(GameSettingKey key, String raw) {
        applyGameOverrideChanges(List.of(new net.methanium.veiled.config.GameSettingOverrideChange.Set(key, raw)));
    }

    void setGameOverride(String id, String raw) {
        var next = net.methanium.veiled.config.GameSettingCatalog.require(id).setOverride(waitingConfig.gameOverrides(), raw);
        saveGameOverrides(next);
    }

    void applyGameOverrideChanges(List<net.methanium.veiled.config.GameSettingOverrideChange> changes) {
        var definitions = changes.stream().map(change -> new net.methanium.veiled.network.payload.setup.ApplyGameSettingOverridesPayload.Change(
            change.key().id(), change instanceof net.methanium.veiled.config.GameSettingOverrideChange.Clear,
            change instanceof net.methanium.veiled.config.GameSettingOverrideChange.Set set ? set.raw() : "")).toList();
        applyGameSettingChanges(definitions);
    }

    void applyGameSettingChanges(List<net.methanium.veiled.network.payload.setup.ApplyGameSettingOverridesPayload.Change> changes) {
        GameConfigOverrides next = waitingConfig.gameOverrides();
        for (var change : changes) {
            var definition = net.methanium.veiled.config.GameSettingCatalog.require(change.setting());
            next = change.clear() ? definition.clearOverride(next) : definition.setOverride(next, change.value());
        }
        saveGameOverrides(next);
    }

    void clearGameOverride(GameSettingKey key) {
        applyGameOverrideChanges(List.of(new net.methanium.veiled.config.GameSettingOverrideChange.Clear(key)));
    }

    void clearGameOverride(String id) {
        var next = net.methanium.veiled.config.GameSettingCatalog.require(id).clearOverride(waitingConfig.gameOverrides());
        saveGameOverrides(next);
    }

    private void saveGameOverrides(GameConfigOverrides next) {
        manager.requireWaiting();
        requireSelectedMapDefaultsStable();
        resolveGameConfig(manager.maps.require(waitingConfig.mapId()), next);
        WaitingConfig candidate = waitingConfig.withGameOverrides(next);
        if (candidate.equals(waitingConfig)) return;
        ConfigStore.saveWaitingConfig(candidate);
        waitingConfig = candidate;
        gameSettingsChanged();
    }

    void clearGameOverrides() {
        manager.requireWaiting();
        requireSelectedMapDefaultsStable();
        GameConfigOverrides next = GameConfigOverrides.none();
        resolveGameConfig(manager.maps.require(waitingConfig.mapId()), next);
        WaitingConfig candidate = waitingConfig.withGameOverrides(next);
        if (candidate.equals(waitingConfig)) return;
        ConfigStore.saveWaitingConfig(candidate);
        waitingConfig = candidate;
        gameSettingsChanged();
    }

    void markRoleSetupDirty() {
        if (manager.session() == null) roleSetupDirty = true;
    }
}
