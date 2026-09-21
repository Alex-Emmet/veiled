package net.methanium.veiled.game.action;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.ConsumptionTiming;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.TargetValidationPolicy;
import net.methanium.veiled.game.ability.AbilityAvailabilityContext;
import net.methanium.veiled.game.ability.AbilityExecutionMode;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.status.StatusFlag;

public final class AbilityExecutor {
    private final GameSession session;

    public AbilityExecutor(GameSession session) {
        this.session = session;
    }

    public AbilityResolution execute(AbilityIntent intent, GameEvent event) {
        GamePlayer actor = session.player(intent.actorId());
        AbilityInstance ability = session.findAbility(actor, intent.abilityInstanceId());
        AbilityDefinition definition = ability.definition();

        boolean paidAtSelection = definition.consumptionTiming() == ConsumptionTiming.ON_SELECTION
            || definition.consumptionTiming() == ConsumptionTiming.ON_LOCK;
        if (!ownerMayResolve(actor, definition, event) || (!paidAtSelection && !ability.hasUses())) {
            return failed(ability, intent);
        }

        if (!definition.availabilityRule().available(new AbilityAvailabilityContext(session, actor, ability, event))) {
            return failed(ability, intent);
        }

        if (session.statuses().hasFlag(actor, StatusFlag.BLOCK_ACTIVE_ABILITIES)
                && definition.actionWindow() != net.methanium.veiled.game.ability.ActionWindow.NONE) {
            return failed(ability, intent);
        }

        if (definition.targetValidationPolicy() == TargetValidationPolicy.SELECTION_AND_RESOLUTION
                && !definition.targetRule().valid(new net.methanium.veiled.game.ability.TargetValidationContext(
                    session, actor, ability), intent.target())) {
            consumeAttemptIfNeeded(ability);
            return failed(ability, intent);
        }

        consumeAttemptIfNeeded(ability);
        if (ability.executionMode() == AbilityExecutionMode.DUD) {
            if (definition.consumptionTiming() == ConsumptionTiming.ON_SUCCESS) ability.consume();
            return new AbilityResolution(ability, intent, new ResolutionAccumulator(), true);
        }
        ResolutionAccumulator output = new ResolutionAccumulator();
        boolean success = definition.effect().resolve(
            new ResolutionContext(session, ability, event, intent.actorId()), intent, output);

        if (success && definition.consumptionTiming() == ConsumptionTiming.ON_SUCCESS) {
            ability.consume();
        }

        session.audit("ability_resolution", intent.abilityInstanceId() + ":" + success);
        return new AbilityResolution(ability, intent, output, success);
    }

    private void consumeAttemptIfNeeded(AbilityInstance ability) {
        if (ability.definition().consumptionTiming() == ConsumptionTiming.ON_RESOLUTION_ATTEMPT) {
            ability.consume();
        }
    }

    private boolean ownerMayResolve(GamePlayer actor, AbilityDefinition definition, GameEvent event) {
        return switch (definition.ownerLifePolicy()) {
            case ALIVE_ONLY -> actor.alive();
            case DEAD_ONLY -> !actor.alive();
            case ALIVE_OR_DEAD -> true;
            case ON_DEATH_ONLY -> event instanceof GameEvent.PlayerDied died
                && died.player().equals(actor.id());
        };
    }

    private AbilityResolution failed(AbilityInstance ability, AbilityIntent intent) {
        session.audit("ability_resolution", intent.abilityInstanceId() + ":false");
        return new AbilityResolution(ability, intent, new ResolutionAccumulator(), false);
    }
}
