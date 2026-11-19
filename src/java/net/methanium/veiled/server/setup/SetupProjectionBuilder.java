package net.methanium.veiled.server.setup;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.*;

import net.methanium.veiled.server.runtime.*;
import net.methanium.veiled.server.setup.*;

import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload;
import net.methanium.veiled.network.view.setup.roster.RosterSetupView;
import net.methanium.veiled.network.view.setup.settings.GameSettingsView;

import net.methanium.veiled.config.presets.RosterPreset;
import net.methanium.veiled.config.model.WaitingRosterConfig;
import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.GameConfigResolver;
import net.methanium.veiled.config.validation.GameConfigValidator;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.search.RosterConfigurationValidator;
import net.methanium.veiled.game.session.state.RoleRuleValues;
import net.methanium.veiled.game.session.state.MatchParameters;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyIssue;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.setup.room.MatchSetupView;
import net.methanium.veiled.network.view.setup.room.MatchSetupIssueView;
import net.methanium.veiled.network.view.setup.room.MatchSetupMapView;
import net.methanium.veiled.network.view.setup.roster.MatchSetupRosterView;


public final class SetupProjectionBuilder {
    public interface Inputs {
        net.methanium.veiled.game.content.ContentCatalog content();
        RosterConfigurationValidator rosterValidator();
        net.methanium.veiled.game.content.role.synergy.RoleSynergyValidator synergyValidator();
        net.methanium.veiled.config.model.WaitingRosterConfigurationEditor rosterEditor();
        net.methanium.veiled.map.persistence.MapRepository maps();
        net.methanium.veiled.infrastructure.world.WorldState templateState(MapDefinition map);
        boolean hasCompiledAcoustics(MapDefinition map);
        net.methanium.veiled.config.presets.MatchPresetRepository matchPresets();
        boolean installedSources();
        MapDefinition matchMap(String id);
        MapDefinition requireMatchMap(String id);
        java.util.Collection<MapDefinition> matchMaps();
        void requireWaitingState();
        List<UUID> waitingParticipants();
        WaitingRoster.Snapshot waitingRosterSnapshot();
        List<net.methanium.veiled.server.PlayerConnectionCoordinator.WaitingPlayerStatus> waitingPlayerStatuses();
        UUID roomEpoch();
        long editorRevision();
        long rosterRevision();
        AdministrationAvailability administrationAvailability();
        GameStartCheck checkStart();
    }

    private final Inputs source;
    private final java.util.function.Supplier<WaitingConfig> waitingConfig;
    private final java.util.function.LongSupplier waitingConfigRevision;
    private final java.util.function.Consumer<WaitingConfig> validate;
    private final java.util.function.BiFunction<MapDefinition, GameConfigOverrides, GameConfig> resolve;
    private final Map<SynergyKey, List<RoleSynergyIssue>> synergyCache = new java.util.LinkedHashMap<>(16, .75f, true);
    private long roleSetupRevision;
    private long setupSnapshotRevision;
    private SetupSnapshotPayload preparedSetup;
    public record SynergyKey(RosterConfiguration configuration, int playerCount, RoleRuleValues rules) {}
    private record SetupSnapshotInputs(UUID epoch, long configRevision, long editorRevision, long rosterRevision,
            MatchSetupView match, RosterSetupView roster, GameSettingsView settings,
            List<net.methanium.veiled.network.view.setup.settings.MatchPresetOptionView> presets, boolean presetLoadFailed) {}
    private SetupSnapshotInputs cachedSnapshotInputs;
    private long setupProjectionGeneration;
    private record PreparedSetupKey(UUID epoch, long configRevision, long generation, long editor, long roster, Object availability,
            List<net.methanium.veiled.server.PlayerConnectionCoordinator.WaitingPlayerStatus> participants, List<?> maps, List<net.methanium.veiled.config.presets.MatchPreset> presets, boolean presetLoadFailed, List<?> worldStates) {}
    private PreparedSetupKey preparedSetupKey;
    private record RoleSetupInputs(WaitingRosterConfig roster, int playerCount, RoleRuleValues rules, List<RoleSynergyIssue> synergy) {}
    private RoleSetupInputs cachedRoleSetupInputs;
    private net.methanium.veiled.network.view.setup.roster.RosterSetupView cachedRoleSetup;
    private long gameSettingsRevision;
    private long matchSetupRevision;
    private MatchSetupView cachedMatchSetup;
    private record CompatibilityKey(MapDefinition map, int playerCount, GameConfig config,
            net.methanium.veiled.infrastructure.world.WorldState state) {}
    private record CachedCompatibility(CompatibilityKey key, net.methanium.veiled.map.publication.MapCompatibilityReport report) {}
    private final Map<String, CachedCompatibility> compatibilityCache = new HashMap<>();


    public SetupProjectionBuilder(Inputs inputs, java.util.function.Supplier<WaitingConfig> waitingConfig,
            java.util.function.LongSupplier waitingConfigRevision,
            java.util.function.Consumer<WaitingConfig> validate,
            java.util.function.BiFunction<MapDefinition, GameConfigOverrides, GameConfig> resolve) {
        this.source = inputs;
        this.waitingConfig = waitingConfig;
        this.waitingConfigRevision = waitingConfigRevision;
        this.validate = validate;
        this.resolve = resolve;
    }

    private WaitingConfig waitingConfig() { return waitingConfig.get(); }
    private long waitingConfigRevision() { return waitingConfigRevision.getAsLong(); }
    private void validateWaitingConfiguration(WaitingConfig candidate) { validate.accept(candidate); }
    private GameConfig resolveGameConfig(MapDefinition map, GameConfigOverrides overrides) { return resolve.apply(map, overrides); }
    private RosterConfigurationValidator.Result validateRosterConfiguration(RosterConfiguration configuration, int count) {
        return source.rosterValidator().validate(configuration, count);
    }
    public long gameSettingsRevision() { return gameSettingsRevision; }
    public void gameSettingsChanged() { gameSettingsRevision++; invalidate(); }
    public void invalidate() { setupProjectionGeneration++; }

    public List<RoleSynergyIssue> roleSynergyIssues(RosterConfiguration configuration, int playerCount) {
        if (!validateRosterConfiguration(configuration, playerCount).valid()) return List.of();
        var key = new SynergyKey(configuration, playerCount, lobbyRoleRules(configuration));
        return cachedSynergyIssues(configuration, playerCount, key);
    }

    private RoleRuleValues lobbyRoleRules(RosterConfiguration configuration) {
        RoleRuleValues rules = null;
        if (waitingConfig().mapId() != null) {
            var map = source.matchMap(waitingConfig().mapId());
            if (map != null && map.kind() == net.methanium.veiled.map.model.MapKind.MATCH) {
                var effective = GameConfigResolver.resolve(map.gameDefaults(), waitingConfig().gameOverrides());
                if (GameConfigValidator.issues(effective).isEmpty())
                    rules = MatchParameters.resolveRoleRules(effective, configuration);
            }
        }
        return rules;
    }

    public List<RoleSynergyIssue> cachedSynergyIssues(RosterConfiguration configuration, int playerCount, SynergyKey key) {
        var previous = synergyCache.get(key);
        if (previous != null) return previous;
        var result = source.synergyValidator().analyze(configuration, playerCount, key.rules());
        if (synergyCache.size() == 32) synergyCache.remove(synergyCache.keySet().iterator().next());
        synergyCache.put(key, result);
        return result;
    }

    public net.methanium.veiled.network.view.setup.roster.RosterSetupView rosterSetupView() {
        source.requireWaitingState();
        RosterConfiguration configuration = waitingConfig().roster().configuration();
        java.util.Set<String> selectedRoles = configuration.possibleRoleIds();
        int playerCount = source.waitingParticipants().size();
        var synergy = roleSynergyIssues(configuration, playerCount);
        var inputs = new RoleSetupInputs(waitingConfig().roster(), playerCount, lobbyRoleRules(configuration), synergy);
        if (inputs.equals(cachedRoleSetupInputs)) return cachedRoleSetup;
        var validation = validateRosterConfiguration(configuration, playerCount);
        List<net.methanium.veiled.network.view.setup.roster.RoleSetupIssueView> issues = validation.issues().stream()
            .map(net.methanium.veiled.network.projection.setup.RosterIssueProjector::project)
            .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        synergy.forEach(warning -> issues.add(
            new net.methanium.veiled.network.view.setup.roster.RoleSetupIssueView(
                net.methanium.veiled.network.view.setup.roster.RoleSetupIssueSeverity.WARNING, warning.code(), warning.arguments())));
        issues.sort(java.util.Comparator.comparing((net.methanium.veiled.network.view.setup.roster.RoleSetupIssueView issue) ->
            issue.severity() != net.methanium.veiled.network.view.setup.roster.RoleSetupIssueSeverity.ERROR)
            .thenComparing(net.methanium.veiled.network.view.setup.roster.RoleSetupIssueView::code));
        List<net.methanium.veiled.network.view.setup.roster.RoleSetupArchetypeView> summaries = new ArrayList<>();
        for (var archetype : net.methanium.veiled.game.content.role.definition.RoleArchetype.values()) {
            int candidates = (int) selectedRoles.stream().map(source.content().roles()::get)
                .filter(role -> role != null && role.archetype() == archetype)
                .map(role -> net.methanium.veiled.game.content.role.definition.RoleFamilies.publicRoleId(role.id())).distinct().count();
            summaries.add(new net.methanium.veiled.network.view.setup.roster.RoleSetupArchetypeView(
                archetype.name(), configuration.publicCounts().get(archetype), candidates));
        }
        List<net.methanium.veiled.network.view.setup.roster.RoleSetupEntryView> roles = source.content().allRoles().stream()
            .filter(role -> !role.id().equals("goon_burdener"))
            .sorted(java.util.Comparator.comparing(net.methanium.veiled.game.content.role.definition.RoleDefinition::archetype)
                .thenComparing(net.methanium.veiled.game.content.role.definition.RoleDefinition::id))
            .map(role -> {
                var variants = role.id().equals("goon") ? net.methanium.veiled.game.content.role.definition.RoleFamilies.GOON : java.util.Set.of(role.id());
                return new net.methanium.veiled.network.view.setup.roster.RoleSetupEntryView(
                    net.methanium.veiled.network.projection.gameplay.RoleViewProjector.project(role),
                    variants.stream().anyMatch(selectedRoles::contains),
                    variants.stream().allMatch(validation.impossibleRoles()::contains),
                    variants.stream().anyMatch(validation.guaranteedRoles()::contains));
            })
            .toList();
        List<net.methanium.veiled.network.view.setup.roster.RosterPresetOptionView> presets = source.content().presets().values().stream()
            .sorted(java.util.Comparator.comparing(RosterPreset::id))
            .map(preset -> new net.methanium.veiled.network.view.setup.roster.RosterPresetOptionView(
                preset.id(), preset.supports(playerCount), preset.countsByPlayerCount().keySet().stream().sorted().toList())).toList();
        cachedRoleSetupInputs = inputs;
        cachedRoleSetup = new net.methanium.veiled.network.view.setup.roster.RosterSetupView(++roleSetupRevision,
            waitingConfig().roster().sourcePresetId(), playerCount, presets, summaries, roles, issues);
        return cachedRoleSetup;
    }

    public net.methanium.veiled.infrastructure.world.WorldState mapWorldState(MapDefinition map) {
        if (net.methanium.veiled.map.persistence.MapDefinitionMigration.isLegacyWorldReference(map)) {
            return net.methanium.veiled.infrastructure.world.WorldState.UNAVAILABLE;
        }
        return source.installedSources() ? net.methanium.veiled.infrastructure.world.WorldState.AVAILABLE : source.templateState(map);
    }

    public net.methanium.veiled.map.publication.MapCompatibilityReport analyzeMap(MapDefinition map, int playerCount) {
        return analyzeMap(map, playerCount, mapWorldState(map));
    }

    public net.methanium.veiled.map.publication.MapCompatibilityReport analyzeMap(
            MapDefinition map, int playerCount, net.methanium.veiled.infrastructure.world.WorldState state) {
        GameConfig config = resolveGameConfig(map, waitingConfig().gameOverrides());
        return cachedCompatibility(map, playerCount, config, state);
    }

    private net.methanium.veiled.map.publication.MapCompatibilityReport cachedCompatibility(MapDefinition map, int playerCount,
            GameConfig config, net.methanium.veiled.infrastructure.world.WorldState state) {
        var key = new CompatibilityKey(map, playerCount, config, state);
        var previous = compatibilityCache.get(map.id());
        if (previous != null && previous.key().equals(key)) return previous.report();
        var report = source.maps().analyzeCompatibility(map, playerCount, config, state);
        compatibilityCache.put(map.id(), new CachedCompatibility(key, report));
        return report;
    }
    public net.methanium.veiled.network.view.setup.settings.GameSettingsView gameSettingsView() {
        return gameSettingsView(waitingConfig(), source.waitingRosterSnapshot().participants().size());
    }

    public net.methanium.veiled.network.view.setup.settings.GameSettingsView gameSettingsView(WaitingConfig candidate, int playerCount) {
        MapDefinition map = source.requireMatchMap(candidate.mapId());
        GameConfig defaults = map.gameDefaults();
        GameConfigOverrides overrides = candidate.gameOverrides();
        GameConfig effective = GameConfigResolver.resolve(defaults, overrides);
        List<net.methanium.veiled.config.validation.ConfigValidationIssue> issues = new ArrayList<>();
        var gameConfigIssues = GameConfigValidator.issues(effective);
        issues.addAll(gameConfigIssues);
        issues.addAll(net.methanium.veiled.config.validation.MatchGameConfigValidator.issues(
            effective, candidate.roster().configuration(), playerCount));
        boolean hasInvalidGameConfig = !gameConfigIssues.isEmpty();
        java.util.Map<String, Object> resolvedRoleValues = hasInvalidGameConfig
            ? java.util.Map.of()
            : net.methanium.veiled.game.session.state.MatchParameters.resolveRoleRules(effective, candidate.roster().configuration()).values();
        List<net.methanium.veiled.network.view.setup.settings.GameSettingEntryView> entries =
            net.methanium.veiled.config.settings.GameSettingCatalog.all().stream().map(key -> {
                Object override = key.overrideValue(overrides);
                Object effectiveValue = resolvedRoleValues.getOrDefault(key.id(), key.configuredValue(effective));
                return new net.methanium.veiled.network.view.setup.settings.GameSettingEntryView(key.id(),
                    key.format(key.configuredValue(defaults)), override == null ? null : key.format(override),
                    key.format(effectiveValue), key.type().name(),
                    key.inputValue(override != null ? override : key.configuredValue(effective)),
                    key.inputValue(key.configuredValue(defaults)));
            }).toList();
        return new net.methanium.veiled.network.view.setup.settings.GameSettingsView(gameSettingsRevision, map.id(), entries,
            issues.stream().map(issue -> new net.methanium.veiled.network.view.setup.settings.GameConfigIssueView(
                issue.code(), issue.settingId(), issue.arguments())).toList());
    }
    public SetupSnapshotPayload setupSnapshot(UUID requestId) {
        var maps = List.copyOf(source.matchMaps());
        var key = new PreparedSetupKey(source.roomEpoch(), waitingConfigRevision(), setupProjectionGeneration, source.editorRevision(), source.rosterRevision(),
            source.administrationAvailability(), List.copyOf(source.waitingPlayerStatuses()), maps, List.copyOf(source.matchPresets().all()),
            source.matchPresets().hasLoadError(), maps.stream().map(this::mapWorldState).toList());
        if (preparedSetup == null || !key.equals(preparedSetupKey)) {
            preparedSetup = buildSetupSnapshot(SetupSnapshotPayload.PUSH, key);
            preparedSetupKey = key;
        }
        var source = preparedSetup;
        return new SetupSnapshotPayload(source.roomEpoch(), source.configRevision(), source.editorContextRevision(), source.rosterRevision(),
            requestId, source.revision(), source.matchSetup(), source.rosterSetup(), source.gameSettings(), source.matchPresets(), source.matchPresetLoadFailed());
    }

    private SetupSnapshotPayload buildSetupSnapshot(UUID requestId, PreparedSetupKey key) {
        var match = matchSetupView();
        var roster = rosterSetupView();
        var settings = waitingConfig().mapId() != null && source.matchMap(waitingConfig().mapId()) != null
            ? gameSettingsView() : null;
        int count = roster.playerCount();
        var presets = key.presets().stream()
            .map(preset -> projectMatchPreset(preset, count)).toList();
        boolean presetLoadFailed = key.presetLoadFailed();
        var inputs = new SetupSnapshotInputs(key.epoch(), key.configRevision(), key.editor(),
            key.roster(), match, roster, settings, presets, presetLoadFailed);
        if (!inputs.equals(cachedSnapshotInputs)) {
            cachedSnapshotInputs = inputs;
            setupSnapshotRevision++;
        }
        return new SetupSnapshotPayload(key.epoch(), key.configRevision(), key.editor(),
            key.roster(), requestId, setupSnapshotRevision, match, roster, settings, presets,
            presetLoadFailed);
    }

    private net.methanium.veiled.network.view.setup.settings.MatchPresetOptionView projectMatchPreset(
            net.methanium.veiled.config.presets.MatchPreset preset, int playerCount) {
        var rosterPreset = source.content().presets().get(preset.rosterPresetId());
        boolean supportsCount = rosterPreset != null && rosterPreset.supports(playerCount);
        if (!supportsCount) return invalidPresetView(preset,
            "error.veiled.roster.preset_player_count_unsupported", false);

        String targetMapId = preset.mapId() == null ? waitingConfig().mapId() : preset.mapId();
        if (targetMapId == null) return invalidPresetView(preset, "error.veiled.setup.no_map_selected", true);
        MapDefinition targetMap = source.matchMap(targetMapId);
        if (targetMap == null) return invalidPresetView(preset, "error.veiled.map.not_found", true);

        try {
            WaitingRosterConfig roster = source.rosterEditor().applyPreset(preset.rosterPresetId(), playerCount);
            WaitingConfig candidate = new WaitingConfig(targetMapId, roster, preset.gameOverrides());
            validateWaitingConfiguration(candidate);
            GameConfig proposed = resolveGameConfig(targetMap, preset.gameOverrides());
            var compatibility = source.maps().analyzeCompatibility(targetMap, playerCount, proposed, mapWorldState(targetMap));
            if (!compatibility.compatible())
                return invalidPresetView(preset, "error.veiled.match_preset.invalid", true);

            MapDefinition currentMap = waitingConfig().mapId() == null ? null : source.matchMap(waitingConfig().mapId());
            GameConfig current = currentMap == null ? null : resolveGameConfig(currentMap, waitingConfig().gameOverrides());
            var proposedRoleValues = net.methanium.veiled.game.session.state.MatchParameters.resolveRoleRules(
                proposed, roster.configuration()).values();
            var currentRoleValues = current == null ? Map.<String, Object>of()
                : net.methanium.veiled.game.session.state.MatchParameters.resolveRoleRules(
                    current, waitingConfig().roster().configuration()).values();
            var changes = new ArrayList<net.methanium.veiled.network.view.setup.settings.MatchPresetSettingDifferenceView>();
            if (current != null) {
                for (var setting : net.methanium.veiled.config.settings.GameSettingCatalog.all()) {
                    Object before = currentRoleValues.getOrDefault(setting.id(), setting.configuredValue(current));
                    Object after = proposedRoleValues.getOrDefault(setting.id(), setting.configuredValue(proposed));
                    if (!java.util.Objects.equals(before, after)) changes.add(
                        new net.methanium.veiled.network.view.setup.settings.MatchPresetSettingDifferenceView(
                            setting.id(), setting.format(before), setting.format(after)));
                }
            }
            return new net.methanium.veiled.network.view.setup.settings.MatchPresetOptionView(preset.id(),
                preset.rosterPresetId(), preset.mapId(), true, true, "", List.copyOf(changes));
        } catch (RuntimeException failure) {
            return invalidPresetView(preset, "error.veiled.match_preset.invalid", true);
        }
    }

    private static net.methanium.veiled.network.view.setup.settings.MatchPresetOptionView invalidPresetView(
            net.methanium.veiled.config.presets.MatchPreset preset, String errorKey, boolean supportsCount) {
        return new net.methanium.veiled.network.view.setup.settings.MatchPresetOptionView(preset.id(),
            preset.rosterPresetId(), preset.mapId(), supportsCount, false, errorKey, List.of());
    }
    public List<ValidationIssue> matchMapIssues(MapDefinition map, int playerCount) {
        if (map.kind() != net.methanium.veiled.map.model.MapKind.MATCH) {
            return List.of(new ValidationIssue(IssueSeverity.ERROR, "map.kind.match_required", "mapId"));
        }
        if (net.methanium.veiled.map.persistence.MapDefinitionMigration.isLegacyWorldReference(map)) {
            return List.of(new ValidationIssue(IssueSeverity.ERROR, "map.world.legacy", "worldTemplateId",
                List.of(map.id(), map.worldTemplateId())));
        }
        List<ValidationIssue> issues = new ArrayList<>();
        // Invalid effective values must be reported, rather than aborting projection of every map option.
        GameConfig effective = GameConfigResolver.resolve(map.gameDefaults(), waitingConfig().gameOverrides());
        issues.addAll(cachedCompatibility(map, playerCount, effective, mapWorldState(map)).validation().issues());
        if (!source.installedSources() && !source.hasCompiledAcoustics(map)) issues.add(new ValidationIssue(
            IssueSeverity.ERROR, "map.acoustic.missing", "map", List.of(map.id(), Long.toString(map.artifactRevision()))));
        return List.copyOf(issues);
    }

    public static MatchSetupIssueView projectIssue(ValidationIssue issue) {
        return new MatchSetupIssueView(issue.severity(), issue.code(), issue.path(), destination(issue), issue.arguments());
    }

    private static net.methanium.veiled.network.view.setup.room.SetupIssueDestination destination(ValidationIssue issue) {
        var path = issue.path();
        if (path.equals("roster")) return net.methanium.veiled.network.view.setup.room.SetupIssueDestination.ROLES;
        if (path.equals("players")) return net.methanium.veiled.network.view.setup.room.SetupIssueDestination.PARTICIPANTS;
        if (path.equals("presetId")) return net.methanium.veiled.network.view.setup.room.SetupIssueDestination.PRESET_SELECTION;
        if (path.equals("mapId") || issue.code().equals("map.capacity.players"))
            return net.methanium.veiled.network.view.setup.room.SetupIssueDestination.MAP_SELECTION;
        if (path.equals("runtime")) return net.methanium.veiled.network.view.setup.room.SetupIssueDestination.RUNTIME;
        if (net.methanium.veiled.config.settings.GameSettingCatalog.all().stream().anyMatch(key -> key.id().equals(path)))
            return net.methanium.veiled.network.view.setup.room.SetupIssueDestination.GAME_SETTING;
        if (issue.code().startsWith("map.")) return net.methanium.veiled.network.view.setup.room.SetupIssueDestination.MAP_MAINTENANCE;
        return net.methanium.veiled.network.view.setup.room.SetupIssueDestination.NONE;
    }

    public MatchSetupView matchSetupView() {
        var candidate = buildMatchSetupView(matchSetupRevision);
        if (candidate.equals(cachedMatchSetup)) return cachedMatchSetup;
        cachedMatchSetup = candidate.withRevision(++matchSetupRevision);
        return cachedMatchSetup;
    }

    private MatchSetupView buildMatchSetupView(long revision) {
        compatibilityCache.keySet().removeIf(id -> source.matchMap(id) == null);
        int playerCount = source.waitingParticipants().size();
        var roster = waitingConfig().roster().configuration();
        var counts = roster.publicCounts();
        var summary = new MatchSetupRosterView(waitingConfig().roster().sourcePresetId(), playerCount,
            counts.villagers(), counts.burdeners(), counts.accomplices(), counts.instigators(), counts.neutrals(),
            roster.possibleRoleIds().size(), validateRosterConfiguration(roster, playerCount).issues().isEmpty());
        var maps = source.matchMaps().stream()
            .filter(map -> map.kind() == net.methanium.veiled.map.model.MapKind.MATCH)
            .sorted(java.util.Comparator.comparing(MapDefinition::displayName, String.CASE_INSENSITIVE_ORDER))
            .map(map -> {
                var issues = matchMapIssues(map, playerCount);
                return new MatchSetupMapView(map.id(), map.displayName(), map.playerSlots().size(),
                    map.executionPositions().size(), issues.stream().noneMatch(issue -> issue.severity() == IssueSeverity.ERROR),
                    issues.stream().map(SetupProjectionBuilder::projectIssue).toList());
            }).toList();
        int total = 0, timing = 0, rules = 0, advanced = 0, role = 0;
        for (var key : net.methanium.veiled.config.settings.GameSettingCatalog.all()) {
            if (key.overrideValue(waitingConfig().gameOverrides()) == null) continue;
            total++;
            switch (key.section()) {
                case TIMING -> timing++;
                case MATCH_RULES -> rules++;
                case MOVEMENT, PRESENTATION, PROMPTS, VOICE -> advanced++;
                case ROLE -> role++;
            }
        }
        var participants = source.waitingPlayerStatuses().stream().map(player ->
            new net.methanium.veiled.network.view.setup.room.LobbyParticipantView(player.playerId(), player.name(),
                player.state(), player.online(), player.included())).toList();
        var selectedMap = waitingConfig().mapId() == null ? null : source.matchMap(waitingConfig().mapId());
        var defaultLocator = selectedMap == null ? net.methanium.veiled.config.model.LocatorBarMode.DOTS
            : selectedMap.gameDefaults().locatorBarMode();
        var locatorOverride = waitingConfig().gameOverrides().locatorBarMode();
        return new MatchSetupView(revision, summary, waitingConfig().mapId(), total, timing, rules, advanced, role, participants,
            maps, source.checkStart().issues().stream().map(SetupProjectionBuilder::projectIssue).toList(),
            locatorOverride == null ? defaultLocator : locatorOverride, defaultLocator, locatorOverride != null);
    }
}
