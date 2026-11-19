package net.methanium.veiled.game.content.core.roles.policies;

import net.methanium.veiled.game.mechanics.win.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.role.RoleTransformEffect;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.death.model.DeathSource;
import net.methanium.veiled.game.mechanics.death.rules.LethalReplacement;
import net.methanium.veiled.game.mechanics.death.rules.LethalReplacementRule;
import net.methanium.veiled.game.history.life.LethalReplacementRecord;
import net.methanium.veiled.game.history.role.RoleChangeCauseRecord;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.VoteModifier;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteModifierSnapshot;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.mechanics.win.rules.RoleWinRule;
import net.methanium.veiled.game.mechanics.win.rules.StandardWinRules;
import net.methanium.veiled.game.mechanics.win.model.WinPriority;
import net.methanium.veiled.game.mechanics.win.model.WinRecipient;
import net.methanium.veiled.game.mechanics.win.rules.WinSuppressionRule;

public final class MastermindWinRules {
    private MastermindWinRules() {}

    public static final RoleWinRule MASTERMIND_WIN = new RoleWinRule("mastermind_execution", "win.veiled.mastermind.execution",
        WinPriority.ROLE_OVERRIDE, WinRecipient.BAD,
        context -> context.owner().role().memory().getOrDefault(CoreMemoryKeys.MASTERMIND_EXECUTION_OCCURRED, false));
    public static final WinSuppressionRule MASTERMIND_HOLD = new WinSuppressionRule("mastermind_hold",
        Set.of(StandardWinRules.GOOD_NO_INSTIGATOR_ID), context -> context.owner().role().memory()
            .get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND)
            .map(round -> context.session().round() <= round + 1).orElse(false));

}
