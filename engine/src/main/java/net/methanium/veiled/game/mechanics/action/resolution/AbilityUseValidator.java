package net.methanium.veiled.game.mechanics.action.resolution;

import net.methanium.veiled.game.session.state.*;


import net.methanium.veiled.game.mechanics.action.night.NightAdmissionState;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindowRules;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityContext;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.mechanics.status.StatusFlag;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.game.session.error.RuleErrorCode;

public final class AbilityUseValidator {
    private final GameSession session;
    private final NightAdmissionState night;

    public AbilityUseValidator(GameSession session, NightAdmissionState night) {
        this.session = session;
        this.night = night;
    }

    public void validateUse(GamePlayer player, AbilityInstance ability, AbilityTarget target, boolean editing) {
        RuleErrorCode blocked = blockedBeforeTarget(player, ability, editing);
        if (blocked != null) throw GameRuleException.of(blocked);
        AbilityDefinition definition = ability.definition();
        TargetSpec targetSpec = definition.effectiveTargetSpec(new TargetSpecContext(session, player, ability));
        if (!AbilityTargetValidator.valid(session, player, ability, targetSpec, target)) {
            throw new GameRuleException("INVALID_TARGET");
        }
        blocked = blockedAfterTarget(player, ability);
        if (blocked != null) throw GameRuleException.of(blocked);
    }

    public boolean manualSelectionAvailable(GamePlayer player, AbilityInstance ability, boolean editing) {
        return ability.definition().actionWindow() != ActionWindow.NONE
            && blockedBeforeTarget(player, ability, editing) == null
            && blockedAfterTarget(player, ability) == null;
    }

    private RuleErrorCode blockedBeforeTarget(GamePlayer player, AbilityInstance ability, boolean editing) {
        if (ability.definition().actionWindow() == ActionWindow.NIGHT && night.inputsFrozen()) {
            return RuleErrorCode.NIGHT_CHOICES_LOCKED;
        }
        if (ability.nature() != AbilityNature.APPARENT
                && !net.methanium.veiled.game.content.role.synergy.RoleCapabilities.teamAllows(player, ability)) {
            return RuleErrorCode.ABILITY_UNAVAILABLE;
        }
        if (!session.selectedRoles().grantAvailable(ability)) return RuleErrorCode.ABILITY_UNAVAILABLE;
        if (session.content().ruleContributions().blocksAction(session, player, ability))
            return RuleErrorCode.ABILITY_NOT_AVAILABLE;
        AbilityDefinition definition = ability.definition();
        if (!editing && !ability.hasUses()) return RuleErrorCode.NO_USES_REMAINING;
        if (!lifePolicyAllows(player, definition.ownerLifePolicy())) {
            return RuleErrorCode.ABILITY_LIFE_STATE_DISALLOWED;
        }
        if (!definition.availabilityRule().available(new AbilityAvailabilityContext(session, player, ability, null))) {
            return RuleErrorCode.ABILITY_UNAVAILABLE;
        }
        if (session.statuses().hasFlag(player, StatusFlag.BLOCK_ACTIVE_ABILITIES)) {
            return RuleErrorCode.ACTIVE_ABILITIES_BLOCKED;
        }
        ActionWindow window = definition.actionWindow();
        if (window == ActionWindow.NONE) {
            return RuleErrorCode.ABILITY_NOT_MANUAL;
        }
        if (!ActionWindowRules.allows(session, window)) {
            return switch (window) {
                case FREE_DAY -> RuleErrorCode.NOT_FREE_DAY;
                case OPEN_DAY -> RuleErrorCode.NOT_OPEN_DAY;
                case NIGHT -> RuleErrorCode.NOT_NIGHT;
                case ANY_TIME -> RuleErrorCode.ABILITY_WINDOW_CLOSED;
                case NONE -> throw new IllegalStateException("NONE handled above");
            };
        }
        return null;
    }

    private RuleErrorCode blockedAfterTarget(GamePlayer player, AbilityInstance ability) {
        var definition = ability.definition();
        var window = definition.actionWindow();
        if (window == ActionWindow.NIGHT && night.selectionLocked(player.id())) {
            return RuleErrorCode.NIGHT_CHOICES_LOCKED;
        }
        if (window == ActionWindow.NIGHT
                && definition.resolutionTiming() == ResolutionTiming.IMMEDIATE
                && night.immediateSelectionCompleted(ability.instanceId())) {
            return RuleErrorCode.NIGHT_ACTION_ALREADY_USED;
        }
        return null;
    }

    public static boolean lifePolicyAllows(GamePlayer player, OwnerLifePolicy policy) {
        return switch (policy) {
            case ALIVE_ONLY -> player.alive();
            case DEAD_ONLY -> !player.alive();
            case ALIVE_OR_DEAD -> true;
            case ON_DEATH_ONLY -> false;
        };
    }
}
