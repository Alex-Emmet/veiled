package net.methanium.veiled.game.content.core.roles.state;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.action.eligibility.ActionCommitmentScope;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

public final class ActionCommitments implements ActionCommitmentScope {
    private final GameSession session;
    private final Set<SelectedRoleState.Suppression> consumedSuppressions = new HashSet<>();
    private final Set<SelectedRoleState.Redirect> consumedRedirects = new HashSet<>();

    public ActionCommitments(GameSession session) { this.session = session; }

    @Override public ActionCommitmentScope terminalCopy() {
        var scope = new ActionCommitments(session);
        scope.consumedSuppressions.addAll(consumedSuppressions);
        scope.consumedRedirects.addAll(consumedRedirects);
        return scope;
    }

    @Override public boolean suppress(GamePlayer actor, AbilityInstance ability) {
        if (ability.definition().trigger() != AbilityTrigger.ACTIVE_NIGHT) return false;
        for (var token : session.ledger().factValues(SelectedRoleState.Suppression.class)) {
            if (token.target().equals(actor.id()) && token.round() == session.round() && consumedSuppressions.add(token)) return true;
        }
        return false;
    }

    /** Actions use resolution step, seat and ability order; competing redirects use committed ledger order. No chaining. */
    @Override public PreparedRewrite prepareRewrite(AbilityIntent intent, AbilityInstance ability, int selectedRound, TargetSpec selectionSpec) {
        if (ability.definition().trigger() != AbilityTrigger.ACTIVE_NIGHT
                || ability.nature() == AbilityNature.APPARENT
                || intent.target().explicitPlayers().size() != 1) return null;
        UUID original = intent.target().explicitPlayers().getFirst();
        for (var redirect : session.ledger().factValues(SelectedRoleState.Redirect.class)) {
            if (redirect.dueRound() != selectedRound || consumedRedirects.contains(redirect) || !redirect.from().equals(original)) continue;
            var target = intent.target().replaceSinglePlayer(redirect.to());
            var actor = session.player(intent.actorId());
            var spec = selectionSpec == null ? ability.definition().effectiveTargetSpec(new TargetSpecContext(session, actor, ability)) : selectionSpec;
            if (!AbilityTargetValidator.validAtResolution(session, actor, ability, spec, intent.target(), selectedRound)
                    || !AbilityTargetValidator.validAtResolution(session, actor, ability, spec, target, selectedRound)) continue;
            UUID decision = session.ledger().factValues(SelectedRoleState.LockedDecision.class).stream().filter(locked -> locked.round() == selectedRound
                && locked.ability().equals(intent.abilityInstanceId())).map(SelectedRoleState.LockedDecision::decisionId).findFirst().orElse(intent.abilityInstanceId());
            var evidence = new SelectedRoleState.Redirected(decision, redirect.source(), original, redirect.to(), selectedRound);
            consumedRedirects.add(redirect);
            return new Rewrite(target, redirect, evidence);
        }
        return null;
    }

    private final class Rewrite implements PreparedRewrite {
        private final AbilityTarget target;
        private final SelectedRoleState.Redirect redirect;
        private final SelectedRoleState.Redirected evidence;
        private boolean pending = true;

        private Rewrite(AbilityTarget target, SelectedRoleState.Redirect redirect, SelectedRoleState.Redirected evidence) {
            this.target = target;
            this.redirect = redirect;
            this.evidence = evidence;
        }

        @Override public AbilityTarget target() { return target; }

        @Override public void finish(boolean successful, ResolutionAccumulator output) {
            if (!pending) return;
            if (successful) output.causalFact(evidence);
            else consumedRedirects.remove(redirect);
            pending = false;
        }
    }
}
