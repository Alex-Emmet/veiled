package net.methanium.veiled.game.core;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.ability.AbilityAvailability;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.AbilitySuppression;
import net.methanium.veiled.game.ability.AbilitySuppressionKind;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.ability.ActionVisibility;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.ability.DysfunctionPolicy;
import net.methanium.veiled.game.ability.EventRules;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.PendingActionDeathPolicy;
import net.methanium.veiled.game.ability.PromptVisibility;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.ability.TargetExclusion;
import net.methanium.veiled.game.ability.TargetLifeRequirement;
import net.methanium.veiled.game.ability.TargetRules;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.TargetSpecContext;
import net.methanium.veiled.game.ability.TargetValidationPolicy;
import net.methanium.veiled.game.ability.TriggerInteraction;
import net.methanium.veiled.game.ability.UseResetPolicy;
import net.methanium.veiled.game.action.LethalAttempt;
import net.methanium.veiled.game.action.LethalPolicy;
import net.methanium.veiled.game.action.ResolutionAccumulator;
import net.methanium.veiled.game.action.ResolutionContext;
import net.methanium.veiled.game.action.ReviveEffect;
import net.methanium.veiled.game.action.RoleMemoryEffect;
import net.methanium.veiled.game.action.RoleTransformEffect;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.history.WinSuppressionRecord;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.status.StatusExpiry;
import net.methanium.veiled.game.win.StandardWinRules;

final class CoreExpandedActionAbilities {
    private CoreExpandedActionAbilities() {}

    static void initialize() {
        AbilityBuilders.requiredNightAction("exorcist_choose", (context, target) ->
                TargetRules.LIVING_PLAYER.valid(context, target) && previousExorcistTarget(context.session(), context.actor().id(), context.ability())
                    .map(previous -> !previous.equals(((AbilityTarget.PlayerTarget) target).playerId())).orElse(true),
            TargetSpec.player(TargetLifeRequirement.LIVING, true), CoreExpandedActionAbilities::exorcistTargetSpec,
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ActionPolicy.deferred(ResolutionStep.CONTROL)
                .withPendingDeathPolicy(PendingActionDeathPolicy.CANCEL_ON_DEATH),
            (context, intent, out) -> {
                UUID targetId = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                if (context.registration().resolve(targetId).archetype() != RoleArchetype.INSTIGATOR) return true;
                GamePlayer target = context.session().player(targetId);
                if (target.role().definition().archetype() != RoleArchetype.INSTIGATOR) return true;
                Set<UUID> instances = target.abilities().stream()
                    .filter(ability -> ability.definition().trigger() == AbilityTrigger.ACTIVE_NIGHT)
                    .map(AbilityInstance::instanceId).collect(java.util.stream.Collectors.toUnmodifiableSet());
                if (!instances.isEmpty()) out.suppress(new AbilitySuppression(targetId, target.roleGeneration(),
                    AbilitySuppressionKind.ACTIVE_NIGHT, StatusExpiry.START_OF_MORNING, instances));
                return true;
            });
        AbilityBuilders.nightAction("professor_revive", TargetRules.DEAD_PLAYER,
            TargetSpec.player(TargetLifeRequirement.DEAD, false), AbilityAvailability.NOT_FIRST_NIGHT,
            1, UseResetPolicy.NEVER, CoreActionPolicies.LOCKED_POST_LETHAL, (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                if (context.registration().resolve(target).archetype() == RoleArchetype.VILLAGER)
                    out.revive(new ReviveEffect(intent.actorId(), target));
                return true;
            });
        AbilityBuilders.eventTrigger("farmer_succession", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.player().equals(owner.id()) && death.death().logicalPhase() == MatchPhase.NIGHT_RESOLUTION,
            OwnerLifePolicy.ON_DEATH_ONLY, 1, UseResetPolicy.NEVER, (context, intent, out) -> {
                var candidates = context.session().playersBySeat().stream().filter(GamePlayer::alive)
                    .filter(player -> !player.id().equals(intent.actorId()) && player.effectiveTeam() == Team.GOOD).toList();
                if (!candidates.isEmpty()) out.transform(new RoleTransformEffect(intent.actorId(),
                    context.session().random().choose(candidates).id(), "farmer"));
                return true;
            });
        AbilityBuilders.eventTrigger("klutz_choice", AbilityTrigger.ON_DEATH, EventRules.OWNER_DEATH,
            TargetRules.OTHER_LIVING_PLAYER, TargetSpec.publicPlayer(TargetLifeRequirement.LIVING, false),
            ActionPolicy.triggered(ResolutionStep.DEATH_EFFECTS, OwnerLifePolicy.ON_DEATH_ONLY)
                .withTargetValidation(TargetValidationPolicy.SELECTION_ONLY),
            TriggerInteraction.DEFERRED, PromptVisibility.PRIVATE, ActionVisibility.PUBLIC, ChoiceRequirement.REQUIRED,
            PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_SKIP, DysfunctionPolicy.NO_EFFECT,
            (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                boolean evil = context.registration().resolve(target).team() == Team.BAD;
                if (evil) out.causalFact(new net.methanium.veiled.game.win.WinClaim(Team.BAD,
                    net.methanium.veiled.game.win.WinPriority.ROLE_OVERRIDE, "klutz_chose_evil",
                    "win.veiled.klutz.chose_evil", intent.actorId(), "klutz",
                    net.methanium.veiled.game.history.HistoricalIdentity.from(context.session().player(intent.actorId()))));
                return true;
            });
        mastermind();
        AbilityBuilders.requiredNightAction("fang_gu_kill", TargetRules.LIVING_PLAYER,
            TargetSpec.player(TargetLifeRequirement.LIVING, true), AbilityAvailability.NOT_FIRST_NIGHT,
            1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, out) -> {
                out.lethal(new LethalAttempt(intent.actorId(), ((AbilityTarget.PlayerTarget) intent.target()).playerId(),
                    "fang_gu_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
    }

    private static Optional<UUID> previousExorcistTarget(GameSession session, UUID actor, AbilityInstance ability) {
        return session.ledger().selectedAbilityDecision(session.round() - 1, actor, ability.instanceId())
            .flatMap(record -> record.target() instanceof AbilityTarget.PlayerTarget target
                ? Optional.of(target.playerId()) : Optional.empty());
    }

    private static TargetSpec exorcistTargetSpec(TargetSpecContext context) {
        return TargetSpec.player(TargetLifeRequirement.LIVING, true).withExclusions(
            previousExorcistTarget(context.session(), context.actor().id(), context.ability())
                .map(previous -> List.of(new TargetExclusion(previous, "tooltip.veiled.target.exorcist_previous")))
                .orElseGet(List::of));
    }

    private static void mastermind() {
        AbilityBuilders.eventTrigger("mastermind_activate", AbilityTrigger.ON_EXECUTION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerExecuted executed
                && owner.alive() && owner.role().memory().get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND).isEmpty()
                && executed.execution().executedRole().archetype() == RoleArchetype.INSTIGATOR
                && session.winConditions().evaluateIgnoringSuppressions(Set.of("mastermind_hold"))
                    .filter(outcome -> outcome.winningTeam() == Team.GOOD)
                    .filter(outcome -> outcome.ruleId().equals(StandardWinRules.GOOD_NO_INSTIGATOR_ID)).isPresent(),
            OwnerLifePolicy.ALIVE_ONLY, -1, UseResetPolicy.NEVER, (context, intent, out) -> {
                var execution = ((GameEvent.PlayerExecuted) context.event()).execution();
                out.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND, context.session().round()));
                out.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.MASTERMIND_TRIGGER_EXECUTION, execution.deathBatchId()));
                suppressionFact(context, intent, out, WinSuppressionRecord.State.ACTIVATED, execution.deathBatchId());
                return true;
            });
        AbilityBuilders.eventTrigger("mastermind_followup_execution", AbilityTrigger.ON_EXECUTION, EventRules.ANY,
            OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER, (context, intent, out) -> {
                var activated = context.player(intent.actorId()).role().memory().get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND);
                if (activated.isPresent() && context.session().round() == activated.get() + 1)
                    out.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.MASTERMIND_EXECUTION_OCCURRED, true));
                return true;
            });
        AbilityBuilders.eventTrigger("mastermind_clear", AbilityTrigger.ON_MEETING_END, EventRules.ANY,
            OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER, (context, intent, out) -> {
                var memory = context.player(intent.actorId()).role().memory();
                var activated = memory.get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND);
                if (activated.isPresent() && context.session().round() == activated.get() + 1
                        && !memory.getOrDefault(CoreMemoryKeys.MASTERMIND_EXECUTION_OCCURRED, false)) {
                    suppressionFact(context, intent, out, WinSuppressionRecord.State.CLEARED,
                        memory.get(CoreMemoryKeys.MASTERMIND_TRIGGER_EXECUTION).orElse(null));
                    out.roleMemory(new RoleMemoryEffect.Remove(intent.actorId(), CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND));
                    out.roleMemory(new RoleMemoryEffect.Remove(intent.actorId(), CoreMemoryKeys.MASTERMIND_EXECUTION_OCCURRED));
                    out.roleMemory(new RoleMemoryEffect.Remove(intent.actorId(), CoreMemoryKeys.MASTERMIND_TRIGGER_EXECUTION));
                }
                return true;
            });
    }

    private static void suppressionFact(ResolutionContext context, AbilityIntent intent, ResolutionAccumulator out,
            WinSuppressionRecord.State state, Long batch) {
        out.causalFact(new WinSuppressionRecord(context.session().round(), intent.actorId(), "mastermind", "mastermind_hold",
            Set.of(StandardWinRules.GOOD_NO_INSTIGATOR_ID), state, batch));
    }
}
