package net.methanium.veiled.game.core;

import static net.methanium.veiled.game.core.CoreInformationAbilities.observe;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.ability.ActionVisibility;
import net.methanium.veiled.game.ability.EventRules;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.PromptVisibility;
import net.methanium.veiled.game.ability.TargetRules;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.TriggerInteraction;
import net.methanium.veiled.game.ability.UseResetPolicy;
import net.methanium.veiled.game.ability.DysfunctionPolicy;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.action.ExecutionEffect;
import net.methanium.veiled.game.action.LethalAttempt;
import net.methanium.veiled.game.action.LethalPolicy;
import net.methanium.veiled.game.action.RoleTransformEffect;
import net.methanium.veiled.game.action.RoleMemoryEffect;
import net.methanium.veiled.game.action.StatusRemoval;
import net.methanium.veiled.game.action.KnowledgeGrant;
import net.methanium.veiled.game.action.PublicNoticeEffect;
import net.methanium.veiled.game.action.ResolutionContext;
import net.methanium.veiled.game.action.ResolutionAccumulator;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.information.InformationQueries;
import net.methanium.veiled.game.information.InformationDomains;
import net.methanium.veiled.game.information.InformationRecipientPolicy;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.information.KnowledgeEntry;
import net.methanium.veiled.game.information.InformationSubject;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

final class CoreEventAbilities {
    private CoreEventAbilities() {}

    static void eventAbilities() {
        registerSaintExecutionQualification();
        tinkererCheck("tinkerer_morning_check", AbilityTrigger.ON_MORNING, EventRules.ANY);
        tinkererCheck("tinkerer_meeting_check", AbilityTrigger.ON_MEETING_START, EventRules.ANY);
        tinkererCheck("tinkerer_evening_check", AbilityTrigger.ON_EVENING, EventRules.ANY);
        tinkererCheck("tinkerer_nominate_check", AbilityTrigger.ON_NOMINATION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerNominated nomination
                && nomination.nominator().equals(owner.id()));
        tinkererCheck("tinkerer_nominated_check", AbilityTrigger.ON_NOMINATION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerNominated nomination
                && nomination.nominee().equals(owner.id()));
        tinkererCheck("tinkerer_yes_vote_check", AbilityTrigger.ON_VOTE_LOCK,
            (session, owner, ability, event) -> event instanceof GameEvent.VoteLocked vote
                && vote.voter().equals(owner.id())
                && vote.intent() == net.methanium.veiled.game.meeting.VoteIntent.YES);
        tinkererCheck("tinkerer_board_check", AbilityTrigger.ON_EXECUTION_BOARD_ENTRY,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerAddedToExecutionBoard board
                && board.player().equals(owner.id()));
        tinkererCheck("tinkerer_early_end_check", AbilityTrigger.ON_EARLY_END_CALL,
            (session, owner, ability, event) -> event instanceof GameEvent.EarlyEndCalled call
                && call.caller().equals(owner.id()));
        tinkererCheck("tinkerer_targeted_check", AbilityTrigger.ON_ABILITY_RESOLVED,
            (session, owner, ability, event) -> event instanceof GameEvent.AbilityResolved resolved
                && resolved.targets(owner.id()));
        tinkererCheck("tinkerer_death_check", AbilityTrigger.ON_DEATH_BATCH, EventRules.ANY);
        AbilityBuilders.eventTrigger("hydra_execution_succession", AbilityTrigger.ON_EXECUTION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerExecuted executed
                && executed.player().equals(owner.id()) && executed.executedRole().roleId().equals("hydra")
                && HydraRules.isActiveHolder(session, owner.id()),
            TargetRules.NONE, TargetSpec.none(), OwnerLifePolicy.ON_DEATH_ONLY, TriggerInteraction.AUTOMATIC,
            PromptVisibility.PRIVATE, DysfunctionPolicy.UNAFFECTED, (context, intent, effects) -> {
                var executed = (GameEvent.PlayerExecuted) context.event();
                var successors = HydraRules.livingAccomplices(context.session());
                var scarletWoman = successors.stream()
                    .filter(player -> player.role().definition().id().equals("scarlet_woman")).findFirst();
                if (scarletWoman.isPresent()) {
                    effects.transform(new RoleTransformEffect(intent.actorId(), scarletWoman.get().id(), "hydra",
                        net.methanium.veiled.game.history.HistoricalIdentity.from(context.session().player(executed.player())), null, executed.execution()));
                    return true;
                }
                revealHydra(context, effects, executed.player());
                if (!successors.isEmpty()) effects.transform(new RoleTransformEffect(intent.actorId(),
                    context.session().random().choose(successors).id(), "hydra",
                    net.methanium.veiled.game.history.HistoricalIdentity.from(context.session().player(executed.player())), null, executed.execution()));
                return true;
            });
        AbilityBuilders.eventTrigger("po_charge_expiry", AbilityTrigger.ON_MORNING, EventRules.ANY,
            OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER, (context, intent, effects) -> {
                context.session().player(intent.actorId()).abilities().stream()
                    .filter(ability -> ability.definition().id().equals("po_kill"))
                    .filter(ability -> {
                        Integer chargeRound = ability.memory().get(CoreMemoryKeys.PO_CHARGE_ROUND).orElse(null);
                        return chargeRound != null && context.session().round() > chargeRound + 1;
                    })
                    .forEach(ability -> effects.abilityMemory(
                        new net.methanium.veiled.game.action.AbilityMemoryEffect.Remove(intent.actorId(),
                            ability.instanceId(), CoreMemoryKeys.PO_CHARGE_ROUND)));
                return true;
            });
        AbilityBuilders.eventTrigger("ravenkeeper_info", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.death().logicalPhase() == net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION
                && death.player().equals(owner.id()), TargetRules.OTHER_LIVING_PLAYER, TargetSpec.publicPlayer(true, false),
            OwnerLifePolicy.ON_DEATH_ONLY, TriggerInteraction.PROMPTED, PromptVisibility.PRIVATE,
            ActionVisibility.PRIVATE, ChoiceRequirement.REQUIRED,
            PromptTimeoutPolicies.WAIT_CONNECTED_RANDOM_DISCONNECTED_OR_SKIP_IF_NONE,
            net.methanium.veiled.game.ability.TargetValidationPolicy.SELECTION_ONLY,
            DysfunctionPolicy.UNRELIABLE_INFORMATION,
            (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                observe(effects, intent.actorId(), target, ObservationType.PLAYER_ROLE,
                    InformationQueries.registeredRole(context.registration(), target),
                    InformationRecipientPolicy.ALIVE_OR_DEAD,
                    net.methanium.veiled.game.information.PublicInformationDomains.possibleRegisteredRole(
                        intent.actorId(), target, context.player(target).alive()));
                return true;
            });
        AbilityBuilders.eventTrigger("virgin_trigger", AbilityTrigger.ON_NOMINATION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerNominated nomination
                && nomination.nominee().equals(owner.id())
                && !owner.role().memory().getOrDefault(CoreMemoryKeys.VIRGIN_USED, false), TargetRules.NONE,
            TargetSpec.none(), OwnerLifePolicy.ALIVE_ONLY, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            (context, intent, effects) -> {
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.VIRGIN_USED, true));
                var nomination = (GameEvent.PlayerNominated) context.event();
                if (context.registration().resolve(nomination.nominator()).archetype() == RoleArchetype.VILLAGER) {
                    effects.execution(new ExecutionEffect(intent.actorId(), nomination.nominator(), true));
                }
                return true;
            });
        AbilityBuilders.eventTrigger("grandmother_death", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.causedByInstigatorKill()
                && owner.role().memory().get(CoreMemoryKeys.GRANDMOTHER_LINKED_PLAYER).orElse(null) != null
                && death.player().equals(owner.role().memory().get(CoreMemoryKeys.GRANDMOTHER_LINKED_PLAYER).orElse(null)),
            TargetRules.NONE, TargetSpec.none(), OwnerLifePolicy.ALIVE_ONLY, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            (context, intent, effects) -> {
                effects.lethal(new LethalAttempt(intent.actorId(), intent.actorId(), "grandmother_death", AttackKind.SPECIAL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.eventTrigger("sage_info", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.player().equals(owner.id()) && death.causedByInstigatorKill(), TargetRules.NONE, TargetSpec.none(),
            OwnerLifePolicy.ON_DEATH_ONLY, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                var death = (GameEvent.PlayerDied) context.event();
                UUID instigator = death.sources().stream()
                    .filter(source -> source.attackKind() == AttackKind.DEMON_NIGHT_KILL)
                    .map(net.methanium.veiled.game.death.DeathSource::actor)
                    .findFirst().orElse(null);
                if (instigator == null) return false;
                var decoys = context.session().players().stream()
                    .filter(player -> !player.id().equals(instigator))
                    .filter(player -> !player.id().equals(intent.actorId())).toList();
                if (decoys.isEmpty()) return false;
                List<UUID> pair = java.util.stream.Stream.of(instigator,
                    context.session().random().choose(decoys).id())
                    .sorted(java.util.Comparator.comparingInt(id -> context.session().player(id).seatIndex()))
                    .toList();
                observe(effects, intent.actorId(), null, ObservationType.CUSTOM, InformationValue.players(pair),
                    InformationRecipientPolicy.ALIVE_OR_DEAD,
                    net.methanium.veiled.game.information.PublicInformationDomains.sagePairs(
                        intent.actorId()));
                return true;
            });
        AbilityBuilders.eventTrigger("moonchild_choice", AbilityTrigger.ON_DEATH, EventRules.OWNER_DEATH,
            TargetRules.OTHER_LIVING_PLAYER, TargetSpec.publicPlayer(true, false), OwnerLifePolicy.ON_DEATH_ONLY,
            TriggerInteraction.DEFERRED, PromptVisibility.PRIVATE, ActionVisibility.PUBLIC, ChoiceRequirement.REQUIRED,
            PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_SKIP,
            net.methanium.veiled.game.ability.TargetValidationPolicy.SELECTION_ONLY,
            DysfunctionPolicy.NO_EFFECT,
            net.methanium.veiled.game.ability.DeferredCheckpointPolicy.NIGHT_PREPARATION_OUTSIDE_NIGHT_RESOLUTION, (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                if (context.registration().resolve(target).team() == Team.GOOD)
                    effects.lethal(new LethalAttempt(intent.actorId(), target, "moonchild_choice", AttackKind.SPECIAL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.eventTrigger("butler_clear_master", AbilityTrigger.ON_DEATH, EventRules.OWNER_DEATH,
            OwnerLifePolicy.ON_DEATH_ONLY, -1, UseResetPolicy.NEVER, (context, intent, effects) -> {
                effects.roleMemory(new RoleMemoryEffect.Remove(intent.actorId(), CoreMemoryKeys.BUTLER_MASTER));
                return true;
            });
        AbilityBuilders.eventTrigger("scarlet_woman_change", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && owner.alive() && InstigatorSuccessionRules.scarletClaimsThisDeath(
                    session, owner.id(), death.death()), TargetRules.NONE, TargetSpec.none(), OwnerLifePolicy.ALIVE_ONLY,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, (context, intent, effects) -> {
                var death = (GameEvent.PlayerDied) context.event();
                effects.transform(new RoleTransformEffect(intent.actorId(), intent.actorId(), death.death().victimRole().roleId(),
                    net.methanium.veiled.game.history.HistoricalIdentity.from(context.session().player(death.player())), death.death(), null));
                return true;
            });
        AbilityBuilders.eventTrigger("imp_succession", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.player().equals(owner.id()) && death.sources().stream().anyMatch(source ->
                    source.actor().equals(owner.id()) && "imp_kill".equals(source.abilityId()))
                && InstigatorSuccessionRules.isFirstSelfSuccessionDeathInBatch(session, death.death()), TargetRules.NONE,
            TargetSpec.none(), OwnerLifePolicy.ON_DEATH_ONLY, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            (context, intent, effects) -> {
                var death = (GameEvent.PlayerDied) context.event();
                if (InstigatorSuccessionRules.hasLivingInstigator(context.session())) return true;
                var successor = context.session().players().stream().filter(player -> player.role() != null && player.alive()
                    && player.role().definition().archetype() == RoleArchetype.ACCOMPLICE)
                    .filter(player -> !InstigatorSuccessionRules.reservedForScarletClaim(
                        context.session(), player.id(), death.death())).toList();
                if (!successor.isEmpty()) effects.transform(new RoleTransformEffect(intent.actorId(),
                    context.session().random().choose(successor).id(), "imp",
                    net.methanium.veiled.game.history.HistoricalIdentity.from(context.session().player(death.player())), death.death(), null));
                return true;
            });
        AbilityBuilders.eventTrigger("greater_imp_succession", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.player().equals(owner.id()) && death.sources().stream().anyMatch(source ->
                    source.actor().equals(owner.id()) && "greater_imp_kill".equals(source.abilityId()))
                && InstigatorSuccessionRules.isFirstSelfSuccessionDeathInBatch(session, death.death()), TargetRules.NONE,
            TargetSpec.none(), OwnerLifePolicy.ON_DEATH_ONLY, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            (context, intent, effects) -> {
                var death = (GameEvent.PlayerDied) context.event();
                if (InstigatorSuccessionRules.hasLivingInstigator(context.session())) return true;
                var successors = context.session().players().stream().filter(player -> player.role() != null && player.alive()
                    && player.role().definition().archetype() == RoleArchetype.ACCOMPLICE)
                    .filter(player -> !InstigatorSuccessionRules.reservedForScarletClaim(
                        context.session(), player.id(), death.death())).toList();
                if (!successors.isEmpty()) effects.transform(new RoleTransformEffect(intent.actorId(),
                    context.session().random().choose(successors).id(), "greater_imp",
                    net.methanium.veiled.game.history.HistoricalIdentity.from(context.session().player(death.player())), death.death(), null));
                return true;
            });
        AbilityBuilders.eventTrigger("witch_trigger", AbilityTrigger.ON_NOMINATION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerNominated nomination
                && owner.alive() && session.players().stream().filter(value -> value.alive()).count() > 3
                && session.statuses().find(session.player(nomination.nominator()), CoreStatuses.WITCH_CURSE, owner.id()).isPresent(),
            OwnerLifePolicy.ALIVE_ONLY, -1, UseResetPolicy.NEVER,
            (context, intent, effects) -> {
                var nomination = (GameEvent.PlayerNominated) context.event();
                effects.lethal(new LethalAttempt(intent.actorId(), nomination.nominator(), "witch_trigger", AttackKind.ABILITY_KILL, LethalPolicy.NORMAL));
                effects.removeStatus(new StatusRemoval(intent.actorId(), nomination.nominator(), CoreStatuses.WITCH_CURSE));
                return true;
            });
        AbilityBuilders.eventTrigger("vote_curse_trigger", AbilityTrigger.ON_VOTE_PROGRESS,
            (session, owner, ability, event) -> {
                if (!(event instanceof GameEvent.VoteProgressed progressed) || !progressed.current().qualified()) return false;
                return voteCurseTarget(session, owner.id())
                    .filter(target -> session.player(target).alive())
                    .filter(progressed.current()::effectiveYes)
                    .isPresent();
            }, OwnerLifePolicy.ALIVE_ONLY, -1, UseResetPolicy.NEVER,
            (context, intent, effects) -> {
                UUID target = voteCurseTarget(context.session(), intent.actorId()).orElse(null);
                if (target == null || !context.session().player(target).alive()) return false;
                effects.removeStatus(new StatusRemoval(intent.actorId(), target, CoreStatuses.VOTE_CURSE));
                effects.lethal(new LethalAttempt(intent.actorId(), target, "vote_curse_trigger",
                    AttackKind.ABILITY_KILL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.eventTrigger("agitator_nomination_trigger", AbilityTrigger.ON_NOMINATION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerNominated nomination
                && nomination.nominator().equals(owner.id())
                && session.statuses().find(session.player(nomination.nominee()), CoreStatuses.AGITATOR_MARK, owner.id()).isPresent(),
            OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER, (context, intent, effects) -> {
                var nomination = (GameEvent.PlayerNominated) context.event();
                effects.removeStatus(new StatusRemoval(intent.actorId(), nomination.nominee(), CoreStatuses.AGITATOR_MARK));
                effects.nominationPlacement(new net.methanium.veiled.game.action.NominationPlacementEffect(
                    nomination.nominationId(), new net.methanium.veiled.game.meeting.BoardPlacementEffect(
                        intent.actorId(), "agitator_nomination_trigger",
                        net.methanium.veiled.game.meeting.BoardPlacementEffect.ActivationKind.NOMINATION, true, 1)));
                return true;
            });
        AbilityBuilders.eventTrigger("agitator_vote_trigger", AbilityTrigger.ON_VOTE_LOCK,
            (session, owner, ability, event) -> event instanceof GameEvent.VoteLocked vote
                && vote.voter().equals(owner.id()) && vote.baseYes()
                && session.statuses().find(session.player(vote.nominee()), CoreStatuses.AGITATOR_MARK, owner.id()).isPresent(),
            OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER, (context, intent, effects) -> {
                var vote = (GameEvent.VoteLocked) context.event();
                effects.removeStatus(new StatusRemoval(intent.actorId(), vote.nominee(), CoreStatuses.AGITATOR_MARK));
                effects.nominationPlacement(new net.methanium.veiled.game.action.NominationPlacementEffect(
                    vote.nominationId(), new net.methanium.veiled.game.meeting.BoardPlacementEffect(
                        intent.actorId(), "agitator_vote_trigger",
                        net.methanium.veiled.game.meeting.BoardPlacementEffect.ActivationKind.BASE_YES, true, 1)));
                return true;
            });
    }

    private static void registerSaintExecutionQualification() {
        AbilityBuilders.eventTrigger("saint_execution_qualify", AbilityTrigger.ON_EXECUTION,
            EventRules.OWNER_EXECUTION, OwnerLifePolicy.ALIVE_OR_DEAD, 1, UseResetPolicy.NEVER,
            DysfunctionPolicy.NO_EFFECT, (context, intent, effects) -> {
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(),
                    CoreMemoryKeys.SAINT_EXECUTION_QUALIFIED, true));
                return true;
            });
    }

    private static void tinkererCheck(String id, AbilityTrigger trigger,
            net.methanium.veiled.game.ability.EventRule rule) {
        AbilityBuilders.eventTrigger(id, trigger, rule, OwnerLifePolicy.ALIVE_ONLY, -1,
            UseResetPolicy.NEVER, DysfunctionPolicy.UNAFFECTED, (context, intent, effects) -> {
                if (TinkererRules.deathCheckTriggers(context.session())) {
                    effects.lethal(new LethalAttempt(intent.actorId(), intent.actorId(), id,
                        AttackKind.SPECIAL, LethalPolicy.NORMAL));
                }
                return true;
            });
    }

    static java.util.Optional<UUID> voteCurseTarget(GameSession session, UUID owner) {
        return session.players().stream().filter(GamePlayer::alive)
            .filter(player -> session.statuses().find(player, CoreStatuses.VOTE_CURSE, owner).isPresent())
            .map(GamePlayer::id).findFirst();
    }

    private static void revealHydra(ResolutionContext context, ResolutionAccumulator effects, UUID executedHydra) {
        for (GamePlayer recipient : context.session().players()) {
            effects.knowledge(new KnowledgeGrant(recipient.id(), new KnowledgeEntry(ObservationType.PLAYER_ROLE,
                InformationSubject.of(executedHydra), InformationValue.role("hydra"), "hydra_execution_reveal",
                context.session().round(), context.session().phase())));
        }
        effects.publicNotice(new PublicNoticeEffect(
            "splash.veiled.hydra_revealed.title", "splash.veiled.hydra_revealed.subtitle"));
    }

}
