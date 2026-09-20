package net.methanium.veiled.game;

import net.methanium.veiled.config.PresetRegistry;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.ActionWindow;
import net.methanium.veiled.game.ability.ConsumptionTiming;
import net.methanium.veiled.game.ability.TriggerInteraction;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.Team;

public final class ContentValidator {
    private ContentValidator() {}

    public static void validate() {
        for (RoleDefinition role : RoleRegistry.all()) {
            for (String abilityId : role.abilityIds()) AbilityRegistry.get(abilityId);
        }
        for (var preset : PresetRegistry.all()) {
            for (String roleId : preset.possibleRoleIds()) RoleRegistry.get(roleId);
        }
        for (AbilityDefinition ability : AbilityRegistry.all()) {
            if (ability.maximumUses() < -1) throw new IllegalArgumentException(
                "Invalid maximum uses for " + ability.id());
            if (ability.actionWindow() == ActionWindow.NONE
                    && (ability.consumptionTiming() == ConsumptionTiming.ON_SELECTION
                        || ability.consumptionTiming() == ConsumptionTiming.ON_LOCK)) {
                throw new IllegalArgumentException("Triggered ability " + ability.id()
                    + " uses invalid consumption timing");
            }
            if (ability.targetSpec().minimumPlayers() < 0
                    || ability.targetSpec().maximumPlayers() < ability.targetSpec().minimumPlayers()) {
                throw new IllegalArgumentException("Invalid target spec for " + ability.id());
            }
            if (ability.triggerInteraction() == TriggerInteraction.PROMPTED
                    && ability.targetSpec().kind() == net.methanium.veiled.game.ability.TargetInputKind.NONE) {
                throw new IllegalArgumentException("Prompted ability requires target input: " + ability.id());
            }
            if (ability.trigger() == AbilityTrigger.EACH_NIGHT && ability.actionWindow() != ActionWindow.NONE) {
                throw new IllegalArgumentException("Automatic nightly ability must not have action window: " + ability.id());
            }
            if (ability.eventRule() == null || ability.targetRule() == null || ability.effect() == null) {
                throw new IllegalArgumentException("Incomplete ability definition: " + ability.id());
            }
            if (ability.trigger() == AbilityTrigger.START_OF_GAME && ability.resetPolicy() != net.methanium.veiled.game.ability.UseResetPolicy.NEVER) {
                throw new IllegalArgumentException("Starting information cannot reset: " + ability.id());
            }
        }
        RoleRegistry.all().forEach(role -> {
            if (role.setupHook() == null || role.lethalImmunities() == null) {
                throw new IllegalArgumentException("Incomplete role definition: " + role.id());
            }
            if (role.team() != Team.NEUTRAL && role.winRules().isEmpty()) {
                throw new IllegalArgumentException("Role has no win rules: " + role.id());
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
