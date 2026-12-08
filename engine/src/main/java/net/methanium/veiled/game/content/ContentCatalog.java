package net.methanium.veiled.game.content;

import net.methanium.veiled.game.mechanics.win.evidence.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import java.util.Collection;
import java.util.List;
import net.methanium.veiled.game.content.contract.LethalProductionContract;
import net.methanium.veiled.game.content.core.roles.policies.CoreAcquisitionPolicies;
import net.methanium.veiled.game.content.core.roles.policies.CoreRegistrationBases;
import net.methanium.veiled.game.content.core.roles.policies.CorePotentialManRules;
import net.methanium.veiled.game.content.core.roles.policies.ScapegoatSubstitution;
import net.methanium.veiled.game.content.core.roles.state.HarbingerCommitments;
import net.methanium.veiled.game.content.core.roles.state.ActionCommitments;
import net.methanium.veiled.game.content.core.roles.state.HostageOrders;
import net.methanium.veiled.game.content.core.rules.CoreActionMutation;
import net.methanium.veiled.game.content.core.rules.CoreReplacementAdmissions;
import net.methanium.veiled.game.content.core.rules.CoreVoteObservations;
import net.methanium.veiled.game.content.role.transition.policy.AcquisitionDescriptor;
import net.methanium.veiled.game.knowledge.information.publicmodel.LethalDeclaration;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import net.methanium.veiled.config.presets.RosterPreset;
import net.methanium.veiled.config.presets.PresetRegistry;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;

public record ContentCatalog(Map<String, RoleDefinition> roles, Map<String, AbilityDefinition> abilities,
        Map<String, RosterPreset> presets, java.util.List<net.methanium.veiled.game.mechanics.win.rules.MatchWinBlockerRule> winBlockers,
        Map<String, net.methanium.veiled.game.mechanics.win.evidence.WinEvidenceProvider> winEvidence,
        Map<String, LethalDeclaration> publicLethalDeclarations, Map<String, AcquisitionDescriptor> acquisitionPolicies,
        RoleLifecycleContributions lifecycle, LethalProductionContract lethalProductionContract,
        ContentRuleContributions ruleContributions) {
    public ContentCatalog(Map<String, RoleDefinition> roles, Map<String, AbilityDefinition> abilities, Map<String, RosterPreset> presets,
            List<MatchWinBlockerRule> winBlockers, Map<String, WinEvidenceProvider> winEvidence,
            Map<String, LethalDeclaration> publicLethalDeclarations, Map<String, AcquisitionDescriptor> acquisitionPolicies,
            RoleLifecycleContributions lifecycle, LethalProductionContract lethalProductionContract) {
        this(roles, abilities, presets, winBlockers, winEvidence, publicLethalDeclarations, acquisitionPolicies,
            lifecycle, lethalProductionContract, ContentRuleContributions.NONE);
    }

    public ContentCatalog(Map<String, RoleDefinition> roles,
            Map<String, AbilityDefinition> abilities, Map<String, RosterPreset> presets,
            java.util.List<MatchWinBlockerRule> winBlockers, Map<String, WinEvidenceProvider> winEvidence,
            Map<String, LethalDeclaration> publicLethalDeclarations, Map<String, AcquisitionDescriptor> acquisitionPolicies,
            RoleLifecycleContributions lifecycle) {
        this(roles, abilities, presets, winBlockers, winEvidence, publicLethalDeclarations, acquisitionPolicies,
            lifecycle, LethalProductionContract.LEGACY_PERMISSIVE);
    }

    public ContentCatalog(Map<String, RoleDefinition> roles, Map<String, AbilityDefinition> abilities,
            Map<String, RosterPreset> presets, java.util.List<MatchWinBlockerRule> winBlockers,
            Map<String, WinEvidenceProvider> winEvidence, Map<String, LethalDeclaration> publicLethalDeclarations,
            Map<String, AcquisitionDescriptor> acquisitionPolicies) {
        this(roles, abilities, presets, winBlockers, winEvidence, publicLethalDeclarations, acquisitionPolicies,
            RoleLifecycleContributions.NONE);
    }
    public ContentCatalog(Map<String, RoleDefinition> roles, Map<String, AbilityDefinition> abilities,
            Map<String, RosterPreset> presets, java.util.List<MatchWinBlockerRule> winBlockers,
            Map<String, WinEvidenceProvider> winEvidence) {
        this(roles, abilities, presets, winBlockers, winEvidence, Map.of(), Map.of());
    }
    // Custom catalogues declare their own match blockers; the legacy constructor installs none.
    public ContentCatalog(Map<String, RoleDefinition> roles, Map<String, AbilityDefinition> abilities,
            Map<String, RosterPreset> presets) { this(roles, abilities, presets, java.util.List.of(), Map.of()); }
    public ContentCatalog(Map<String, RoleDefinition> roles, Map<String, AbilityDefinition> abilities,
            Map<String, RosterPreset> presets, java.util.List<net.methanium.veiled.game.mechanics.win.rules.MatchWinBlockerRule> blockers) {
        this(roles, abilities, presets, blockers, Map.of());
    }
    public ContentCatalog {
        java.util.Objects.requireNonNull(lifecycle);
        java.util.Objects.requireNonNull(lethalProductionContract);
        ContentValidator.validatePublicRoleExpansions(roles);
        winBlockers = java.util.List.copyOf(winBlockers);
        winEvidence = Map.copyOf(winEvidence);
        acquisitionPolicies = Map.copyOf(acquisitionPolicies);
        publicLethalDeclarations = Map.copyOf(publicLethalDeclarations);
        for (String id : publicLethalDeclarations.keySet()) {
            if (!abilities.containsKey(id)) throw new IllegalArgumentException("Unknown lethal policy ability " + id);
        }
        for (String id : ruleContributions.replacementAdmissions().keySet()) {
            if (!abilities.containsKey(id)) throw new IllegalArgumentException("Unknown replacement admission ability " + id);
        }
        for (String id : ruleContributions.registrationBases().keySet()) {
            if (!roles.containsKey(id)) throw new IllegalArgumentException("Unknown registration base role " + id);
        }
        for (String id : ruleContributions.voteObservations().keySet()) {
            if (!roles.containsKey(id)) throw new IllegalArgumentException("Unknown vote observation role " + id);
        }
        for (String id : ruleContributions.executionSubstitutions().keySet()) {
            if (!roles.containsKey(id)) throw new IllegalArgumentException("Unknown execution substitution role " + id);
        }
        roles = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(roles));
        abilities = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(abilities));
        abilities.values().forEach(net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinitionValidator::validate);
        presets = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(presets));
    }

    public static ContentCatalog fromRegistries() {
        return new ContentCatalog(RoleRegistry.all().stream().collect(Collectors.toMap(RoleDefinition::id, Function.identity(),
                (first, second) -> { throw new IllegalArgumentException("Duplicate role"); }, java.util.LinkedHashMap::new)),
            AbilityRegistry.all().stream().collect(Collectors.toMap(AbilityDefinition::id, Function.identity(),
                (first, second) -> { throw new IllegalArgumentException("Duplicate ability"); }, java.util.LinkedHashMap::new)),
            PresetRegistry.all().stream().collect(Collectors.toMap(RosterPreset::id, Function.identity(),
                (first, second) -> { throw new IllegalArgumentException("Duplicate preset"); }, java.util.LinkedHashMap::new)),
            net.methanium.veiled.game.content.core.rules.CoreWinBlockers.declarations(),
            net.methanium.veiled.game.content.core.rules.CoreWinEvidence.declarations(),
            net.methanium.veiled.game.content.core.CorePublicLethalPolicies.declarations(), CoreAcquisitionPolicies.declarations(),
            new RoleLifecycleContributions(java.util.List.of(new RoleLifecycleContributions.NightOpening("spy_grimoire",
                round -> round == 0, ability -> ability.definition().id().equals("spy_grimoire"))),
                java.util.List.of(new RoleLifecycleContributions.MorningDeclaration("harbinger_marked", HarbingerCommitments::morningDeclaration)),
                java.util.List.of(new RoleLifecycleContributions.PostInformation("hostage_kill", HostageOrders::postInformation))),
            LethalProductionContract.DECLARED_PRODUCTIONS,
            new ContentRuleContributions(CoreRegistrationBases.declarations(), java.util.List.of(HarbingerCommitments::replacedNightAttack),
                ActionCommitments::new, new CoreActionMutation(), CoreReplacementAdmissions.declarations(),
                CoreVoteObservations.declarations(), Map.of("scapegoat", ScapegoatSubstitution::prepare),
                java.util.List.of(CorePotentialManRules.SETTLEMENT)));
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
        if (preset.mode() == net.methanium.veiled.config.presets.PresetMode.EXPLICIT) return preset.configuredRoleIds();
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
