package net.methanium.veiled.game.core;

import net.methanium.veiled.game.ability.*;
import net.methanium.veiled.game.action.*;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.information.*;

final class CoreProposedScheduledAbilities {
    private CoreProposedScheduledAbilities() {}

    static void initialize() {
        AbilityBuilders.nightAction("ice_witch_defer", TargetRules.NONE, TargetSpec.none(),
            context -> !context.session().nightDeferrals().receivingDeferredNight() && !context.session().nightDeferrals().active(),
            1, UseResetPolicy.NEVER, ActionPolicy.deferred(ResolutionStep.CONTROL)
                .withResolutionTiming(ResolutionTiming.NIGHT_LOCK), DysfunctionPolicy.NO_EFFECT, ActionVisibility.PRIVATE, (context, intent, out) -> {
                    out.causalFact(new net.methanium.veiled.game.action.NightDeferralService.NightDeferred(context.session().round(), intent.actorId()));
                    out.publicNotice(new PublicNoticeEffect("public.veiled.ice_witch.title", "public.veiled.ice_witch.deferred",
                        context.session().playerName(intent.actorId())));
                    return true;
                });
        AbilityBuilders.startInfo("hostage_identity", DysfunctionPolicy.UNAFFECTED, (context, intent, out) -> {
            for (var actor : context.session().playersBySeat()) {
                if (actor.role().definition().archetype() != net.methanium.veiled.game.role.RoleArchetype.INSTIGATOR) continue;
                out.knowledge(new KnowledgeGrant(actor.id(), new KnowledgeEntry(ObservationType.CUSTOM,
                    InformationSubject.none(), InformationValue.player(intent.actorId()), "hostage_identity", 0, context.session().phase())));
            }
            return true;
        });
        AbilityBuilders.dayAction("hostage_kill", ActionWindow.ANY_TIME, TargetRules.NONE, TargetSpec.none(), context ->
                CoreProposedCommitments.authorized(context.session(), context.actor())
                    && context.session().players().stream().anyMatch(player -> player.alive() && player.role().definition().id().equals("hostage"))
                    && (context.session().phase() != net.methanium.veiled.game.MatchPhase.NIGHT_SELECTION
                        || context.session().ledger().timeline().stream().noneMatch(fact -> fact.value() instanceof CoreProposedCommitments.HostageOrder order
                            && order.round() == context.session().round())),
            -1, UseResetPolicy.NEVER, ActionVisibility.PRIVATE, (context, intent, out) -> {
                var target = context.session().playersBySeat().stream().filter(player -> player.alive()
                    && player.role().definition().id().equals("hostage")).findFirst().orElseThrow();
                if (context.session().phase() == net.methanium.veiled.game.MatchPhase.NIGHT_SELECTION)
                    out.causalFact(new CoreProposedCommitments.HostageOrder(intent.actorId(), target.id(), intent.abilityInstanceId(), context.session().round(),
                        new LethalAttempt.SourceRole(context.player(intent.actorId()).role().definition().id(),
                            context.player(intent.actorId()).effectiveTeam(), context.player(intent.actorId()).role().definition().archetype())));
                else out.lethal(new LethalAttempt(intent.actorId(), target.id(), "hostage_kill", AttackKind.ABILITY_KILL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.requiredNightAction("harbinger_mark", TargetRules.LIVING_PLAYER, TargetSpec.player(true, true),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL, (context, intent, out) -> {
                out.causalFact(new CoreProposedCommitments.HarbingerMark(intent.actorId(),
                    ((AbilityTarget.PlayerTarget) intent.target()).playerId(), context.session().round(), context.player(intent.actorId()).roleGeneration()));
                return true;
            });
        AbilityBuilders.requiredNightAction("harbinger_kill", TargetRules.LIVING_PLAYER, TargetSpec.player(true, true),
            context -> CoreProposedCommitments.attackMark(context.session(), context.actor()).isPresent(), 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, out) -> {
                var target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                boolean marked = context.session().selectedRoles().facts(CoreProposedCommitments.HarbingerAttackLocked.class).stream()
                    .filter(locked -> locked.executionId().equals(context.executionId()) && locked.holder().equals(intent.actorId())
                        && locked.roleGeneration() == context.player(intent.actorId()).roleGeneration())
                    .anyMatch(locked -> locked.mark().target().equals(target));
                out.lethal(new LethalAttempt(intent.actorId(), target, "harbinger_kill", AttackKind.DEMON_NIGHT_KILL,
                    marked ? LethalPolicy.UNSTOPPABLE : LethalPolicy.NORMAL));
                return true;
            });
    }
}
