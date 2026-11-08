package net.methanium.veiled.game.core;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.ability.AbilityAvailability;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.ability.EventRules;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.ability.TargetRules;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.UseResetPolicy;
import net.methanium.veiled.game.action.ProtectionEffect;
import net.methanium.veiled.game.action.StatusApplication;
import net.methanium.veiled.game.action.ScheduledLethalCommitment;
import net.methanium.veiled.game.action.ExecutionWinCommitment;
import net.methanium.veiled.game.action.ExecutionPardonCommitment;
import net.methanium.veiled.game.death.LethalAttackScope;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.status.StatusLifetime;

final class CoreAdditionalRoleAbilities {
    private static boolean initialized;

    private CoreAdditionalRoleAbilities() {}

    static void initialize() {
        if (initialized) return;
        initialized = true;

        AbilityBuilders.nightlyEvent("hostess_protection", EventRules.ANY,
            ResolutionStep.PROTECTION_AND_LETHAL, OwnerLifePolicy.ALIVE_ONLY, (context, intent, out) -> {
                var owner = context.session().player(intent.actorId());
                var previous = context.session().seats().previousAlive(owner);
                var next = context.session().seats().nextAlive(owner);
                if (previous == null || next == null || previous.id().equals(next.id())) return true;
                if (previous.effectiveTeam() != Team.GOOD || next.effectiveTeam() != Team.GOOD) return true;
                out.protect(new ProtectionEffect(owner.id(), previous.id(), "hostess_protection", LethalAttackScope.EVIL_NIGHT_KILL));
                out.protect(new ProtectionEffect(owner.id(), next.id(), "hostess_protection", LethalAttackScope.EVIL_NIGHT_KILL));
                return true;
            });

        AbilityBuilders.requiredNightAction("taster_choose", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, out) -> {
                UUID actor = intent.actorId();
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                UUID poisoned = context.session().random().choose(List.of(actor, target));
                UUID protectedPlayer = poisoned.equals(actor) ? target : actor;
                out.status(new StatusApplication(actor, poisoned, CoreStatuses.POISONED, 1,
                    new StatusLifetime.EndOfDay(context.session().round() + 1)));
                out.protect(new ProtectionEffect(actor, protectedPlayer, "taster_choose", LethalAttackScope.EVIL_NIGHT_KILL));
                return true;
            });

        AbilityBuilders.requiredNightAction("innkeeper_choose", TargetRules.exactlyLivingPlayers(2, false),
            TargetSpec.exactlyPlayers(2, net.methanium.veiled.game.ability.TargetLifeRequirement.LIVING, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ActionPolicy.deferred(ResolutionStep.PROTECTION_AND_LETHAL).withTargetValidation(
                net.methanium.veiled.game.ability.TargetValidationPolicy.SELECTION_ONLY),
            net.methanium.veiled.game.ability.DysfunctionPolicy.NO_EFFECT,
            (context, intent, out) -> {
                List<UUID> targets = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                UUID poisoned = context.session().random().choose(targets);
                for (UUID target : targets) {
                    if (!context.session().player(target).alive()) continue;
                    out.protect(new ProtectionEffect(intent.actorId(), target,
                        "innkeeper_choose", LethalAttackScope.NIGHT_KILL));
                }
                if (context.session().player(poisoned).alive()) {
                    out.status(new StatusApplication(intent.actorId(), poisoned, CoreStatuses.POISONED, 1,
                        new StatusLifetime.EndOfDay(context.session().round() + 1)));
                }
                return true;
            });

        AbilityBuilders.eventTrigger("mourner_poison", AbilityTrigger.ON_EXECUTION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerExecuted executed
                && executed.execution().executedRole() != null
                && executed.execution().executedRole().archetype() == net.methanium.veiled.game.role.RoleArchetype.ACCOMPLICE,
            OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER, (context, intent, out) -> {
                for (var player : context.session().playersBySeat()) {
                    if (!player.alive() || player.id().equals(intent.actorId())) continue;
                    out.status(new StatusApplication(intent.actorId(), player.id(), CoreStatuses.POISONED, 1,
                        new StatusLifetime.EndOfDay(context.session().round() + 1)));
                }
                return true;
            });

        AbilityBuilders.eventTrigger("beloved_poison", AbilityTrigger.ON_DEATH, EventRules.OWNER_DEATH,
            OwnerLifePolicy.ON_DEATH_ONLY, -1, UseResetPolicy.NEVER, (context, intent, out) -> {
                List<UUID> living = context.session().playersBySeat().stream()
                    .filter(player -> player.alive()).map(player -> player.id()).toList();
                if (!living.isEmpty()) out.status(new StatusApplication(intent.actorId(),
                    context.session().random().choose(living), CoreStatuses.POISONED, 1,
                    new StatusLifetime.EndOfDay(context.session().round() + 1)));
                return true;
            });

        AbilityBuilders.requiredNightAction("bodyguard_guard", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false),
            net.methanium.veiled.game.ability.TargetSpecResolver.excludingThirdConsecutiveSelection(TargetSpec.player(true, false)),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, out) -> {
                UUID protectedPlayer = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                out.redirectLethal(new net.methanium.veiled.game.action.LethalRedirectEffect(
                    intent.actorId(), protectedPlayer, intent.actorId(), "bodyguard_guard",
                    LethalAttackScope.INSTIGATOR_NIGHT_KILL));
                return true;
            });

        AbilityBuilders.requiredNightAction("pardoner_choose", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.CONTROL, (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                out.status(new StatusApplication(intent.actorId(), target, CoreStatuses.PARDONER_PROTECTION, 1,
                    new StatusLifetime.EndOfDay(context.session().round() + 1)));
                out.executionPardon(new ExecutionPardonCommitment(target, context.session().round() + 1));
                return true;
            });

        AbilityBuilders.requiredNightAction("fearmonger_choose", TargetRules.LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.CONTROL, (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                out.status(new StatusApplication(intent.actorId(), target, CoreStatuses.FEARMONGER_MARK, 1,
                    new StatusLifetime.EndOfDay(context.session().round() + 1)));
                return true;
            });

        AbilityBuilders.eventTrigger("fearmonger_bind_nomination", AbilityTrigger.ON_NOMINATION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerNominated nomination
                && nomination.nominator().equals(owner.id())
                && session.statuses().find(session.player(nomination.nominee()), CoreStatuses.FEARMONGER_MARK, owner.id()).isPresent(),
            TargetRules.NONE, TargetSpec.none(), OwnerLifePolicy.ALIVE_ONLY,
            net.methanium.veiled.game.ability.TriggerInteraction.AUTOMATIC,
            net.methanium.veiled.game.ability.PromptVisibility.PRIVATE,
            net.methanium.veiled.game.ability.ActionVisibility.PRIVATE,
            net.methanium.veiled.game.ability.ChoiceRequirement.OPTIONAL,
            net.methanium.veiled.game.ability.DysfunctionPolicy.NO_EFFECT, (context, intent, out) -> {
                var nomination = (GameEvent.PlayerNominated) context.event();
                out.executionWin(new ExecutionWinCommitment(nomination.nominee(), nomination.nominationId(),
                    context.session().round(), Team.BAD, net.methanium.veiled.game.win.WinPriority.ROLE_OVERRIDE,
                    "fearmonger_execution", "win.veiled.fearmonger.execution"));
                return true;
            });

        AbilityBuilders.eventTrigger("goblin_activate", AbilityTrigger.ON_NOMINATION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerNominated nomination
                && nomination.nominee().equals(owner.id()), TargetRules.NONE, TargetSpec.none(),
            OwnerLifePolicy.ALIVE_ONLY, net.methanium.veiled.game.ability.TriggerInteraction.PROMPTED,
            net.methanium.veiled.game.ability.PromptVisibility.PRIVATE,
            net.methanium.veiled.game.ability.ActionVisibility.PRIVATE,
            net.methanium.veiled.game.ability.ChoiceRequirement.OPTIONAL,
            net.methanium.veiled.game.ability.DysfunctionPolicy.NO_EFFECT, (context, intent, out) -> {
                var nomination = (GameEvent.PlayerNominated) context.event();
                out.executionWin(new ExecutionWinCommitment(intent.actorId(), nomination.nominationId(),
                    context.session().round(), Team.BAD, net.methanium.veiled.game.win.WinPriority.ROLE_OVERRIDE,
                    "goblin_execution", "win.veiled.goblin.execution"));
                return true;
            });

        AbilityBuilders.requiredNightAction("adder_poison", TargetRules.LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.INFORMATION_MODIFIERS, (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                out.status(new StatusApplication(intent.actorId(), target, CoreStatuses.POISONED, 1,
                    new StatusLifetime.AfterNightStep(context.session().round() + 1, ResolutionStep.PROTECTION_AND_LETHAL)));
                out.scheduleLethal(new ScheduledLethalCommitment(target, context.session().round() + 1,
                    ResolutionStep.PROTECTION_AND_LETHAL, net.methanium.veiled.game.death.AttackKind.DEMON_NIGHT_KILL,
                    net.methanium.veiled.game.action.LethalPolicy.NORMAL));
                return true;
            });

        AbilityBuilders.nightAction("lookout_info", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(net.methanium.veiled.game.ability.TargetLifeRequirement.LIVING, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.NEVER, CoreActionPolicies.LOCKED_INFORMATION,
            net.methanium.veiled.game.ability.DysfunctionPolicy.UNRELIABLE_INFORMATION,
            (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                String truth = context.session().player(target).role().definition().id();
                List<List<String>> legal = truthfulLookoutTriples(context.session(), truth);
                if (legal.isEmpty()) throw new IllegalStateException("Lookout has no legal role triple");
                List<String> reading = context.session().random().shuffled(context.session().random().choose(legal));
                out.observe(net.methanium.veiled.game.action.ObservationRequest.modifiable(intent.actorId(),
                    net.methanium.veiled.game.information.InformationSubject.player(target),
                    net.methanium.veiled.game.information.ObservationType.CUSTOM,
                    net.methanium.veiled.game.information.InformationValue.roles(reading),
                    net.methanium.veiled.game.information.InformationRecipientPolicy.ALIVE_OR_DEAD,
                    net.methanium.veiled.game.information.PublicInformationDomains.lookoutTriples(intent.actorId(), target)));
                return true;
            });
    }

    private static List<List<String>> truthfulLookoutTriples(net.methanium.veiled.game.GameSession session,
            String trueRole) {
        var ids = new java.util.TreeSet<>(session.possibleRoleIds());
        ids.add(trueRole);
        List<String> roles = List.copyOf(ids);
        List<List<String>> result = new java.util.ArrayList<>();
        for (int first = 0; first < roles.size(); first++) {
            for (int second = first + 1; second < roles.size(); second++) {
                for (int third = second + 1; third < roles.size(); third++) {
                    List<String> triple = List.of(roles.get(first), roles.get(second), roles.get(third));
                    if (!triple.contains(trueRole)) continue;
                    boolean good = triple.stream().map(session.content()::role).anyMatch(role -> role.team() == Team.GOOD);
                    boolean bad = triple.stream().map(session.content()::role).anyMatch(role -> role.team() == Team.BAD);
                    if (good && bad) result.add(triple);
                }
            }
        }
        return List.copyOf(result);
    }
}
