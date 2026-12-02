package net.methanium.veiled.game.content.core.abilities.action;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.core.abilities.policy.ActionPolicy;

import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;

public final class SelectedAttackAbilities {
    private SelectedAttackAbilities() {}

    public static TargetSpec tyrantSpec(GameSession session) {
        int maximum = session.ledger().hadSuccessfulExecution(session.round()) ? 1 : 2;
        return TargetSpec.playerList(1, maximum, true, false);
    }

    public static void registerTyrant() {
        AbilityBuilders.requiredNightAction("tyrant_kill", (context, target) -> target instanceof AbilityTarget.PlayerListTarget list
                && !list.players().isEmpty() && list.players().size() <= tyrantSpec(context.session()).maximumPlayers(),
            TargetSpec.playerList(1, 2, true, false), context -> tyrantSpec(context.session()), AbilityAvailability.NOT_FIRST_NIGHT,
            1, UseResetPolicy.EACH_NIGHT, ActionPolicy.lockedDeferred(ResolutionStep.PROTECTION_AND_LETHAL), (context, intent, out) -> {
                for (UUID victim : intent.target().explicitPlayers()) {
                    if (!context.player(victim).alive()) continue;
                    out.lethal(new LethalAttempt(intent.actorId(), victim,
                        "tyrant_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                }
                return true;
            });
    }
}
