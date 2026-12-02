package net.methanium.veiled.game.content.core.roles.state;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

import net.methanium.veiled.game.mechanics.action.effect.knowledge.PublicNoticeEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.intent.LockedNightAction;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.*;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

public final class HarbingerCommitments {
    private HarbingerCommitments() {}

    public record HarbingerMark(UUID source, UUID target, int round, int roleGeneration) implements net.methanium.veiled.game.history.HistoryFact {}
    public record HarbingerAttackLocked(net.methanium.veiled.game.history.action.ActionExecutionId executionId,
            HarbingerMark mark, UUID holder, int roleGeneration) implements net.methanium.veiled.game.history.HistoryFact {}


    public static java.util.Optional<HarbingerMark> attackMark(GameSession session) {
        return session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(HarbingerMark.class::isInstance).map(HarbingerMark.class::cast)
            .filter(mark -> mark.round() + 1 == session.round()).findFirst();
    }

    public static java.util.Optional<HarbingerMark> attackMark(GameSession session,
            net.methanium.veiled.game.participant.player.GamePlayer actor) {
        if (!actor.alive() || actor.effectiveTeam() != Team.BAD
                || actor.role().definition().archetype() != RoleArchetype.INSTIGATOR) return java.util.Optional.empty();
        return session.selectedRoles().facts(HarbingerMark.class).stream()
            .filter(mark -> mark.round() + 1 == session.round()).filter(mark -> {
                UUID holder = mark.source();
                int generation = mark.roleGeneration();
                for (var succession : session.selectedRoles().facts(net.methanium.veiled.game.history.role.SuccessionRecord.class)) {
                    if (succession.predecessor().player().equals(holder) && succession.predecessor().roleGeneration() == generation) {
                        holder = succession.successorAfter().player();
                        generation = succession.successorAfter().roleGeneration();
                    }
                }
                return actor.id().equals(holder) && actor.roleGeneration() == generation;
            }).findFirst();
    }

    public static void locked(GameSession session, LockedNightAction action) {
        if (!action.ability().definition().id().equals("harbinger_kill")
                || action.ability().nature() == AbilityNature.APPARENT) return;
        attackMark(session, session.player(action.actor())).ifPresent(mark -> session.ledger().causalFact(session.factContext(),
            new HarbingerAttackLocked(action.executionId(), mark, action.actor(), action.ownerRoleGeneration())));
    }

    public static boolean replacedNightAttack(GameSession session, net.methanium.veiled.game.participant.player.GamePlayer actor, AbilityInstance ability) {
        if (ability.nature() == net.methanium.veiled.game.mechanics.ability.definition.AbilityNature.APPARENT)
            return !ability.definition().id().equals("harbinger_kill") && !ability.definition().id().equals("hydra_consensus")
                && session.apparentRoles().harbingerAttack(actor)
                && ability.definition().resolutionStep() == ResolutionStep.PROTECTION_AND_LETHAL;
        return !ability.definition().id().equals("harbinger_kill") && attackMark(session, actor).isPresent()
            && ability.definition().resolutionStep() == ResolutionStep.PROTECTION_AND_LETHAL
            && (ability.definition().trigger() == AbilityTrigger.ACTIVE_NIGHT || ability.definition().trigger() == AbilityTrigger.EACH_NIGHT);
    }

    public static void announceMorning(GameSession session) {
        for (var fact : session.ledger().timeline()) {
            if (!(fact.value() instanceof HarbingerMark mark) || mark.round() + 1 != session.round()) continue;
            var notice = new PublicNoticeEffect("public.veiled.harbinger.title", "public.veiled.harbinger.marked", session.playerName(mark.target()));
            session.recordPublicDeclaration(notice);
            session.presentation().noticeAll(new net.methanium.veiled.game.session.contract.MatchNotice(net.methanium.veiled.game.session.contract.MatchNotice.Kind.PUBLIC_DECLARATION, notice.titleTranslationKey(), notice.subtitleTranslationKey(), notice.argument(), "declaration"));
        }
    }
}
