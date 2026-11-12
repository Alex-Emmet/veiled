package net.methanium.veiled.game.core;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.*;
import net.methanium.veiled.game.action.*;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

public final class CoreProposedCommitments {
    private CoreProposedCommitments() {}
    public record HarbingerMark(UUID source, UUID target, int round, int roleGeneration) {}
    public record HarbingerAttackLocked(net.methanium.veiled.game.history.ActionExecutionId executionId,
            HarbingerMark mark, UUID holder, int roleGeneration) {}
    public record HostageOrder(UUID source, UUID target, UUID ability, int round, LethalAttempt.SourceRole sourceRole) {}

    public static java.util.Optional<HarbingerMark> attackMark(GameSession session) {
        return session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(HarbingerMark.class::isInstance).map(HarbingerMark.class::cast)
            .filter(mark -> mark.round() + 1 == session.round()).findFirst();
    }

    public static java.util.Optional<HarbingerMark> attackMark(GameSession session,
            net.methanium.veiled.game.player.GamePlayer actor) {
        if (!actor.alive() || actor.effectiveTeam() != Team.BAD
                || actor.role().definition().archetype() != RoleArchetype.INSTIGATOR) return java.util.Optional.empty();
        return session.selectedRoles().facts(HarbingerMark.class).stream()
            .filter(mark -> mark.round() + 1 == session.round()).filter(mark -> {
                UUID holder = mark.source();
                int generation = mark.roleGeneration();
                for (var succession : session.selectedRoles().facts(net.methanium.veiled.game.history.SuccessionRecord.class)) {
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

    public static boolean authorized(GameSession session, net.methanium.veiled.game.player.GamePlayer player) {
        return player.role() != null && player.alive() && player.effectiveTeam() == Team.BAD
            && player.role().definition().archetype() == RoleArchetype.INSTIGATOR
            && session.playersBySeat().stream().filter(candidate -> candidate.alive()
                && candidate.role().definition().archetype() == RoleArchetype.INSTIGATOR).findFirst()
                .map(candidate -> candidate.id().equals(player.id())).orElse(false);
    }

    public static void refreshPermissions(GameSession session) {
        for (var actor : session.playersBySeat()) {
            if (actor.role() == null || actor.role().definition().archetype() != RoleArchetype.INSTIGATOR) continue;
            boolean hostage = session.players().stream().anyMatch(player -> player.role() != null
                && player.role().definition().id().equals("hostage"));
            if (hostage && actor.abilities().stream().noneMatch(ability -> ability.definition().id().equals("hostage_kill")))
                actor.abilities().add(session.newAbilityInstance(actor, session.content().ability("hostage_kill")));
            if (session.possibleRoleIds().contains("harbinger")
                    && actor.abilities().stream().noneMatch(ability -> ability.definition().id().equals("harbinger_kill")))
                actor.abilities().add(session.newAbilityInstance(actor, session.content().ability("harbinger_kill")));
        }
    }

    public static boolean replacedNightAttack(GameSession session, net.methanium.veiled.game.player.GamePlayer actor, AbilityInstance ability) {
        if (ability.nature() == net.methanium.veiled.game.ability.AbilityNature.APPARENT)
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
            session.presentation().splashAll(notice.titleTranslationKey(), notice.subtitleTranslationKey(), notice.argument(),
                net.methanium.veiled.network.notice.UiNoticePriority.PUBLIC_DECLARATION, "declaration");
        }
    }

    public static List<AbilityResolution> endNightHostageOrders(GameSession session) {
        var orders = session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(HostageOrder.class::isInstance).map(HostageOrder.class::cast)
            .filter(order -> order.round() == session.round() || session.nightDeferrals().wasDeferred(order.round())
                && order.round() + 1 == session.round()).toList();
        return orders.stream().map(order -> {
            var ability = new AbilityInstance(session.content().ability("hostage_kill"));
            var out = new ResolutionAccumulator();
            out.lethal(new LethalAttempt(order.source(), order.target(), "hostage_kill", AttackKind.ABILITY_KILL, LethalPolicy.NORMAL, order.sourceRole()));
            return new AbilityResolution(ability, new AbilityIntent(order.source(), order.ability(), new AbilityTarget.NoTarget()), out, true);
        }).toList();
    }
}
