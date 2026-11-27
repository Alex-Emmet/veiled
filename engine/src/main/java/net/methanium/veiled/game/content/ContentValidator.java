package net.methanium.veiled.game.content;

import net.methanium.veiled.game.content.role.synergy.RoleCapabilities;
import net.methanium.veiled.game.content.role.synergy.RoleCapability;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.config.presets.PresetRegistry;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindowRules;
import net.methanium.veiled.game.mechanics.ability.policy.ConsumptionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.definition.RoleScores;
import net.methanium.veiled.game.content.role.roster.search.RosterPlanner;
import net.methanium.veiled.game.content.role.roster.search.RosterConfigurationValidator;

public final class ContentValidator {
    private ContentValidator() {}

    public static void validatePublicRoleExpansions(java.util.Map<String, RoleDefinition> roles) {
        for (var role : roles.values()) {
            for (var expansion : role.setup().publicExpansions()) {
                for (var ids : List.of(expansion.producedRoleIds(), expansion.requiredRoleIds())) {
                    for (String id : ids) {
                        if (!roles.containsKey(id)) throw new IllegalArgumentException("Unknown public expansion role " + id);
                    }
                }
            }
        }
    }

    public static void validate() {
        net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters.validate();
        for (RoleDefinition role : RoleRegistry.all()) {
            for (String abilityId : role.abilityIds()) AbilityRegistry.get(abilityId);
            var identity = new net.methanium.veiled.game.knowledge.information.registration.RegistrationIdentity(role.id(), role.team(), role.archetype());
            for (var binding : role.registrationModifiers()) {
                if (binding.modifier().publicPossibilities(java.util.List.copyOf(RoleRegistry.all()), identity).isEmpty())
                    throw new IllegalArgumentException("Registration modifier has no public possibilities: " + role.id());
            }
            if (role.scores() == null
                    || !role.scores().equals(RoleScores.UNSCORED)
                        && (role.scores().complexity() < 0 || role.scores().stability() < 1
                            || role.scores().mimicry() < RoleScores.MIMICRY_NOT_APPLICABLE)) {
                throw new IllegalArgumentException("Role has invalid scores: " + role.id());
            }
        }
        ContentCatalog content = ContentCatalog.fromRegistries();
        RoleCapabilities.validate(content);
        for (String id : content.abilities().keySet()) {
            if (RoleCapabilities.abilityHas(id, RoleCapability.CAUSES_ABILITY_ATTACK_DEATH)
                    && !content.publicLethalDeclarations().containsKey(id))
                throw new IllegalArgumentException("Missing public lethal declaration for " + id);
        }
        RosterPlanner planner = new RosterPlanner(content);
        RosterConfigurationValidator validator = new RosterConfigurationValidator(content, planner);
        for (var preset : content.presets().values()) {
            for (int playerCount : preset.countsByPlayerCount().keySet()) {
                var configuration = content.resolvePreset(preset, playerCount);
                var result = validator.validate(configuration, playerCount);
                if (!result.valid()) throw new IllegalArgumentException("Invalid built-in preset '" + preset.id()
                    + "' for " + playerCount + " players: " + result.issues());
            }
        }
        for (AbilityDefinition ability : AbilityRegistry.all()) net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinitionValidator.validate(ability);
        RoleRegistry.all().forEach(role -> {
            if (role.setupHook() == null || role.lethalImmunities() == null) {
                throw new IllegalArgumentException("Incomplete role definition: " + role.id());
            }
            role.winRules().forEach(rule -> {
                if (rule.id() == null || rule.id().isBlank() || rule.descriptionTranslationKey() == null
                        || rule.descriptionTranslationKey().isBlank() || rule.priority() == null
                        || rule.recipient() == null || rule.predicate() == null) {
                    throw new IllegalArgumentException("Invalid win rule on role: " + role.id());
                }
            });
            role.winSuppressions().forEach(rule -> {
                if (rule.id() == null || rule.id().isBlank() || rule.predicate() == null
                        || rule.suppressedRuleIds().stream().anyMatch(id -> id == null || id.isBlank())) {
                    throw new IllegalArgumentException("Invalid win suppression on role: " + role.id());
                }
            });
        });
    }

}
