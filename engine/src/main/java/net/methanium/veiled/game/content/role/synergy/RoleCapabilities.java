package net.methanium.veiled.game.content.role.synergy;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import java.util.Set;
import net.methanium.veiled.config.role.CoreRoleRuleSettings;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.RoleRuleValues;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;

public final class RoleCapabilities {
    private RoleCapabilities() {}

    private static final java.util.Map<String, Set<RoleCapability>> ABILITIES = new java.util.HashMap<>();

    public static void declare(String abilityId, RoleCapability... capabilities) {
        var combined = java.util.EnumSet.noneOf(RoleCapability.class);
        combined.addAll(ABILITIES.getOrDefault(abilityId, Set.of()));
        combined.addAll(java.util.List.of(capabilities));
        ABILITIES.put(abilityId, Set.copyOf(combined));
    }

    public static boolean abilityHas(String id, RoleCapability capability) {
        return ABILITIES.getOrDefault(id, Set.of()).contains(capability);
    }

    public static boolean teamAllows(net.methanium.veiled.game.participant.player.GamePlayer actor,
            net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance ability) {
        return !abilityHas(ability.definition().id(), RoleCapability.INSTIGATOR_NIGHT_KILL)
            || actor.effectiveTeam() == net.methanium.veiled.game.content.role.definition.Team.BAD;
    }

    public static void validate(ContentCatalog content) {
        ABILITIES.keySet().forEach(content::ability);
    }

    public static boolean has(RoleDefinition role, ContentCatalog content, RoleCapability capability) {
        return switch (capability) {
            case CAN_DIFFER_SHOWN_COUNTED_VOTE -> !role.voteModifiers().isEmpty()
                || declared(role, capability);
            case MODIFIES_REGISTRATION -> !role.registrationModifiers().isEmpty() || declared(role, capability);
            case SELECTS_NIGHT_TARGETS -> role.abilityIds().stream().map(content::ability)
                .anyMatch(ability -> ability.trigger() == AbilityTrigger.ACTIVE_NIGHT
                    && ability.targetSpec().maximumPlayers() > 0) || declared(role, capability);
            case HAS_REDIRECTABLE_NIGHT_INTENT -> role.abilityIds().stream().map(content::ability)
                .anyMatch(ability -> ability.trigger() == AbilityTrigger.ACTIVE_NIGHT
                    && ability.targetSpec().minimumPlayers() <= 1
                    && ability.targetSpec().maximumPlayers() >= 1);
            case HAS_ACTIVE_NIGHT_SELECTION -> role.abilityIds().stream().map(content::ability)
                .anyMatch(ability -> ability.trigger() == AbilityTrigger.ACTIVE_NIGHT
                    && (ability.targetSpec().maximumPlayers() > 0
                        || ability.choiceRequirement() != net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement.OPTIONAL));
            case SELECTS_OTHER_PLAYER_AT_NIGHT -> role.abilityIds().stream().map(content::ability)
                .anyMatch(ability -> ability.trigger() == AbilityTrigger.ACTIVE_NIGHT
                    && ability.targetSpec().maximumPlayers() > 0
                    && !ability.targetSpec().allowSelf()) || declared(role, capability);
            default -> declared(role, capability);
        };
    }

    private static boolean declared(RoleDefinition role, RoleCapability capability) {
        return role.abilityIds().stream().anyMatch(id -> ABILITIES.getOrDefault(id, Set.of()).contains(capability));
    }

    // Attack effects producing DEMON_NIGHT_KILL, including conditional and scheduled attacks.
    public static final Set<String> INSTIGATOR_NIGHT_KILL = Set.of(
        "imp", "hydra", "shabaloth", "po", "greater_imp", "fang_gu", "hitman", "hunter", "scythe", "adder", "headsman",
        "tribunal", "marionettist", "tyrant", "mimic", "reaper", "harbinger");

    public static boolean canProduceInstigatorNightKill(String roleId) {
        return INSTIGATOR_NIGHT_KILL.contains(roleId);
    }

    public static boolean hasSuppressibleNightAction(RoleDefinition role, ContentCatalog content,
            RoleRuleValues rules) {
        if (role.archetype() != RoleArchetype.INSTIGATOR) return false;
        if (role.id().equals("plaguebearer") && rules.get(CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL) == 0)
            return false;
        return role.abilityIds().stream().map(content::ability)
            .anyMatch(ability -> ability.trigger() == AbilityTrigger.ACTIVE_NIGHT);
    }
}
