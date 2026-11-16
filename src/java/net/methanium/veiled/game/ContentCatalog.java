package net.methanium.veiled.game;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import net.methanium.veiled.config.RosterPreset;
import net.methanium.veiled.config.PresetRegistry;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RosterConfiguration;

public record ContentCatalog(Map<String, RoleDefinition> roles, Map<String, AbilityDefinition> abilities,
        Map<String, RosterPreset> presets, java.util.List<net.methanium.veiled.game.win.MatchWinBlockerRule> winBlockers,
        Map<String, net.methanium.veiled.game.win.WinEvidenceProvider> winEvidence) {
    // Custom catalogues declare their own match blockers; the legacy constructor installs none.
    public ContentCatalog(Map<String, RoleDefinition> roles, Map<String, AbilityDefinition> abilities,
            Map<String, RosterPreset> presets) { this(roles, abilities, presets, java.util.List.of(), Map.of()); }
    public ContentCatalog(Map<String, RoleDefinition> roles, Map<String, AbilityDefinition> abilities,
            Map<String, RosterPreset> presets, java.util.List<net.methanium.veiled.game.win.MatchWinBlockerRule> blockers) {
        this(roles, abilities, presets, blockers, Map.of());
    }
    public ContentCatalog {
        winBlockers = java.util.List.copyOf(winBlockers);
        winEvidence = Map.copyOf(winEvidence);
        roles = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(roles));
        abilities = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(abilities));
        presets = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(presets));
    }

    public static ContentCatalog fromRegistries() {
        return new ContentCatalog(RoleRegistry.all().stream().collect(Collectors.toMap(RoleDefinition::id, Function.identity(),
                (first, second) -> { throw new IllegalArgumentException("Duplicate role"); }, java.util.LinkedHashMap::new)),
            AbilityRegistry.all().stream().collect(Collectors.toMap(AbilityDefinition::id, Function.identity(),
                (first, second) -> { throw new IllegalArgumentException("Duplicate ability"); }, java.util.LinkedHashMap::new)),
            PresetRegistry.all().stream().collect(Collectors.toMap(RosterPreset::id, Function.identity(),
                (first, second) -> { throw new IllegalArgumentException("Duplicate preset"); }, java.util.LinkedHashMap::new)),
            net.methanium.veiled.game.core.CoreWinBlockers.declarations(),
            net.methanium.veiled.game.core.CoreWinEvidence.declarations());
    }

    public RoleDefinition role(String id) {
        RoleDefinition role = roles.get(id);
        if (role == null) throw new IllegalArgumentException("Unknown role " + id);
        return role;
    }

    public AbilityDefinition ability(String id) {
        AbilityDefinition ability = abilities.get(id);
        if (ability == null) throw new IllegalArgumentException("Unknown ability " + id);
        return ability;
    }

    public RosterPreset preset(String id) {
        RosterPreset preset = presets.get(id);
        if (preset == null) throw new IllegalArgumentException("Unknown preset " + id);
        return preset;
    }

    public Collection<RoleDefinition> allRoles() {
        return roles.values();
    }

    public Set<String> possibleRoleIds(RosterPreset preset) {
        if (preset.mode() == net.methanium.veiled.config.PresetMode.EXPLICIT) return preset.configuredRoleIds();
        java.util.LinkedHashSet<String> result = roles.values().stream()
            .filter(role -> role.scores().stability() >= Math.max(3, preset.minimumStability()))
            .map(RoleDefinition::id).sorted().collect(Collectors.toCollection(java.util.LinkedHashSet::new));
        result.addAll(preset.configuredRoleIds());
        return java.util.Collections.unmodifiableSet(result);
    }

    public RosterConfiguration resolvePreset(RosterPreset preset, int playerCount) {
        return new RosterConfiguration(preset.countsFor(playerCount), possibleRoleIds(preset));
    }

    public RosterConfiguration resolvePreset(String presetId, int playerCount) {
        return resolvePreset(preset(presetId), playerCount);
    }
}
