package net.methanium.veiled.game;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.config.PresetRegistry;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.ActionWindow;
import net.methanium.veiled.game.ability.ConsumptionTiming;
import net.methanium.veiled.game.ability.ResolutionTiming;
import net.methanium.veiled.game.ability.TargetInputKind;
import net.methanium.veiled.game.ability.UseResetPolicy;
import net.methanium.veiled.game.ability.TriggerInteraction;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.role.RoleScores;
import net.methanium.veiled.game.role.RosterAllocator;

public final class ContentValidator {
    private ContentValidator() {}

    public static void validate() {
        net.methanium.veiled.game.core.CoreRoleParameters.validate();
        for (RoleDefinition role : RoleRegistry.all()) {
            for (String abilityId : role.abilityIds()) AbilityRegistry.get(abilityId);
            if (role.scores() == null
                    || role.scores().complexity() < 0 || role.scores().stability() < 1
                    || role.scores().mimicry() < RoleScores.MIMICRY_NOT_APPLICABLE) {
                throw new IllegalArgumentException("Role has invalid scores: " + role.id());
            }
        }
        for (var preset : PresetRegistry.all()) {
            for (String roleId : preset.possibleRoleIds()) RoleRegistry.get(roleId);
            for (var entry : preset.countsByPlayerCount().entrySet()) {
                if (entry.getValue().total() != entry.getKey()) {
                    throw new IllegalArgumentException("Preset count mismatch: " + preset.id() + " at " + entry.getKey());
                }
            }
            if (preset.mode() == net.methanium.veiled.config.PresetMode.AUTO
                    && preset.possibleRoleIds().stream().map(RoleRegistry::get)
                        .anyMatch(role -> !role.scores().stableForAuto())) {
                throw new IllegalArgumentException("Auto preset contains an ineligible role: " + preset.id());
            }
            if (preset.mode() == net.methanium.veiled.config.PresetMode.AUTO) {
                for (int playerCount : preset.countsByPlayerCount().keySet()) {
                    List<UUID> players = java.util.stream.IntStream.range(0, playerCount)
                        .mapToObj(ignored -> UUID.randomUUID()).toList();
                    for (int seed = 0; seed < 3; seed++) {
                        new RosterAllocator().allocate(players, preset, List.of(), new java.util.Random(seed));
                    }
                }
            }
        }
        for (AbilityDefinition ability : AbilityRegistry.all()) validateAbility(ability);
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

    static void validateAbility(AbilityDefinition ability) {
            if (ability.maximumUses() < -1) throw invalid(ability, "maximumUses must be >= -1");
            if (ability.actionWindow() == ActionWindow.NONE
                    && (ability.consumptionTiming() == ConsumptionTiming.ON_SELECTION
                        || ability.consumptionTiming() == ConsumptionTiming.ON_LOCK)) {
                throw invalid(ability, "automatic/triggered abilities cannot consume on selection or lock");
            }
            if (ability.consumptionTiming() == ConsumptionTiming.ON_LOCK) {
                if (ability.actionWindow() != ActionWindow.NIGHT) {
                    throw invalid(ability, "ON_LOCK requires a NIGHT action window");
                }
                if (ability.resolutionTiming() != ResolutionTiming.NIGHT_END) {
                    throw invalid(ability, "ON_LOCK requires NIGHT_END resolution");
                }
            }
            if (ability.actionWindow() == ActionWindow.FREE_DAY
                    && ability.resolutionTiming() == ResolutionTiming.NIGHT_END) {
                throw invalid(ability, "FREE_DAY ability cannot resolve at NIGHT_END");
            }
            if (ability.targetSpec().minimumPlayers() < 0
                    || ability.targetSpec().maximumPlayers() < ability.targetSpec().minimumPlayers()) {
                throw invalid(ability, "invalid target player count");
            }
            if (ability.triggerInteraction() == TriggerInteraction.PROMPTED
                    && ability.targetSpec().kind() == TargetInputKind.NONE) {
                throw invalid(ability, "prompted ability requires target input");
            }
            if (ability.triggerInteraction() == TriggerInteraction.PROMPTED
                    && ability.promptTimeoutPolicy() == null) {
                throw invalid(ability, ability.choiceRequirement() == net.methanium.veiled.game.ability.ChoiceRequirement.REQUIRED
                    ? "required prompted ability must define timeout behavior"
                    : "prompted ability has no timeout policy");
            }
            if (ability.triggerInteraction() == TriggerInteraction.PROMPTED
                    && ability.choiceRequirement() == net.methanium.veiled.game.ability.ChoiceRequirement.REQUIRED
                    && !ability.promptTimeoutPolicy().guaranteesDisconnectedRecovery()) {
                throw invalid(ability, "required prompted ability must define disconnect recovery");
            }
            if (ability.triggerInteraction() == TriggerInteraction.PROMPTED
                    && ability.choiceRequirement() == net.methanium.veiled.game.ability.ChoiceRequirement.REQUIRED
                    && ability.targetSpecResolver() == null
                    && !ability.promptTimeoutPolicy().supportsDisconnectedRecovery(ability.targetSpec().kind())) {
                throw invalid(ability, "disconnect recovery policy does not support target kind "
                    + ability.targetSpec().kind());
            }
            if (ability.trigger() == AbilityTrigger.EACH_NIGHT && ability.actionWindow() != ActionWindow.NONE) {
                throw invalid(ability, "automatic nightly ability must not have an action window");
            }
            if (ability.eventRule() == null || ability.targetRule() == null || ability.effect() == null) {
                throw invalid(ability, "incomplete ability definition");
            }
            if (ability.trigger() == AbilityTrigger.START_OF_GAME && ability.resetPolicy() != UseResetPolicy.NEVER) {
                throw invalid(ability, "starting information cannot reset");
            }
    }

    private static IllegalArgumentException invalid(AbilityDefinition ability, String message) {
        return new IllegalArgumentException("Invalid ability " + ability.id() + ": " + message);
    }
}
