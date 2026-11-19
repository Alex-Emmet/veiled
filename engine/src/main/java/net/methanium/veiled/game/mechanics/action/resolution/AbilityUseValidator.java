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

public final class AbilityUseValidator {
    private final GameSession session;
    private final NightAdmissionState night;

    public AbilityUseValidator(GameSession session, NightAdmissionState night) {
        this.session = session;
        this.night = night;
    }

    public void validateUse(GamePlayer player, AbilityInstance ability, AbilityTarget target, boolean editing) {
        if (ability.definition().actionWindow() == ActionWindow.NIGHT && night.inputsFrozen()) throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        if (ability.nature() != AbilityNature.APPARENT
                && !net.methanium.veiled.game.content.role.synergy.RoleCapabilities.teamAllows(player, ability)) throw new GameRuleException("ABILITY_UNAVAILABLE");
        if (!session.selectedRoles().grantAvailable(ability)) throw new GameRuleException("ABILITY_UNAVAILABLE");
        if (net.methanium.veiled.game.content.core.roles.state.HarbingerCommitments.replacedNightAttack(session, player, ability))
            throw new GameRuleException("ABILITY_NOT_AVAILABLE");
        AbilityDefinition definition = ability.definition();
        if (!editing && !ability.hasUses()) throw new GameRuleException("NO_USES_REMAINING");
        if (!lifePolicyAllows(player, definition.ownerLifePolicy())) {
            throw new GameRuleException("ABILITY_LIFE_STATE_DISALLOWED");
        }
        if (!definition.availabilityRule().available(new AbilityAvailabilityContext(session, player, ability, null))) {
            throw new GameRuleException("ABILITY_UNAVAILABLE");
        }
        if (session.statuses().hasFlag(player, StatusFlag.BLOCK_ACTIVE_ABILITIES)) {
            throw new GameRuleException("ACTIVE_ABILITIES_BLOCKED");
        }
        ActionWindow window = definition.actionWindow();
        if (window == ActionWindow.NONE) {
            throw new GameRuleException("ABILITY_NOT_MANUAL");
        }
        if (!ActionWindowRules.allows(session, window)) {
            throw new GameRuleException(switch (window) {
                case FREE_DAY -> "NOT_FREE_DAY";
                case OPEN_DAY -> "NOT_OPEN_DAY";
                case NIGHT -> "NOT_NIGHT";
                case ANY_TIME -> "ABILITY_WINDOW_CLOSED";
                case NONE -> throw new IllegalStateException("NONE handled above");
            });
        }
        TargetSpec targetSpec = definition.effectiveTargetSpec(new TargetSpecContext(session, player, ability));
        if (!AbilityTargetValidator.valid(session, player, ability, targetSpec, target)) {
            throw new GameRuleException("INVALID_TARGET");
        }
        if (window == ActionWindow.NIGHT && night.selectionLocked(player.id())) {
            throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        }
        if (window == ActionWindow.NIGHT
                && definition.resolutionTiming() == ResolutionTiming.IMMEDIATE
                && night.immediateSelectionCompleted(ability.instanceId())) {
            throw new GameRuleException("NIGHT_ACTION_ALREADY_USED");
        }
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
