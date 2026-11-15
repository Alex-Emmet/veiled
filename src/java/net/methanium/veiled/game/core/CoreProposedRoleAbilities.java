package net.methanium.veiled.game.core;

import java.util.UUID;

import net.methanium.veiled.game.ability.AbilityAvailability;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.DysfunctionPolicy;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.ability.TargetRules;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.UseResetPolicy;
import net.methanium.veiled.game.action.LethalAttempt;
import net.methanium.veiled.game.action.LethalPolicy;
import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.history.MatchHistoryQueries;
import net.methanium.veiled.game.history.VoteAuditResult;
import net.methanium.veiled.game.information.InformationRecipientPolicy;
import net.methanium.veiled.game.information.InformationSubject;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.ObservationType;

public final class CoreProposedRoleAbilities {
    private record SentinelNoAttributableAttacker(UUID victim) {}

    private CoreProposedRoleAbilities() {}

    public static void initialize() {
        registerSeatingAndDeathInformation();
        registerReaper();
        CoreProposedRegistrationAbilities.initialize();
        CoreProposedScheduledAbilities.initialize();
        CorePotentialManAbilities.initialize();
        AbilityBuilders.startInfo("twin_pair", DysfunctionPolicy.UNAFFECTED, (context, intent, out) -> {
            var actor = context.player(intent.actorId());
            boolean good = actor.role().definition().id().equals("good_twin");
            var other = context.session().playersBySeat().stream().filter(player -> !player.id().equals(actor.id()) && player.role().definition().id()
                .equals(good ? "evil_twin" : "good_twin")).findFirst().orElseThrow();
            if (good) out.causalFact(new CoreProposedRoleRules.TwinPair(actor.id(), other.id()));
            out.knowledge(new net.methanium.veiled.game.action.KnowledgeGrant(actor.id(),
                new net.methanium.veiled.game.information.KnowledgeEntry(ObservationType.CUSTOM, InformationSubject.none(),
                    InformationValue.player(other.id()), "twin_pair", context.session().round(), context.session().phase())));
            return true;
        });
        AbilityBuilders.eventTrigger("good_twin_execution", net.methanium.veiled.game.ability.AbilityTrigger.ON_EXECUTION,
            (session, owner, ability, event) -> event instanceof net.methanium.veiled.game.event.GameEvent.PlayerExecuted execution
                && execution.player().equals(owner.id()) && execution.executedRole().roleId().equals("good_twin"),
            net.methanium.veiled.game.ability.OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER,
            DysfunctionPolicy.UNAFFECTED,
            (context, intent, out) -> {
                var execution = ((net.methanium.veiled.game.event.GameEvent.PlayerExecuted) context.event()).execution();
                out.executionWin(new net.methanium.veiled.game.action.ExecutionWinCommitment(intent.actorId(),
                    execution.nominationId(), Integer.MAX_VALUE, net.methanium.veiled.game.role.Team.BAD,
                    net.methanium.veiled.game.win.WinPriority.ROLE_OVERRIDE, "good_twin_executed", "win.veiled.good_twin.executed"));
                return true;
            });
        AbilityBuilders.startInfo("goon_slot", DysfunctionPolicy.UNAFFECTED, (context, intent, out) -> {
            out.knowledge(new net.methanium.veiled.game.action.KnowledgeGrant(intent.actorId(),
                new net.methanium.veiled.game.information.KnowledgeEntry(ObservationType.CUSTOM, InformationSubject.none(),
                    InformationValue.archetype(context.player(intent.actorId()).role().definition().rosterArchetype().name()),
                    "goon_slot", context.session().round(), context.session().phase())));
            return true;
        });
        AbilityBuilders.requiredNightAction("censor_choose", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.INFORMATION_MODIFIERS, (context, intent, out) -> {
                out.causalFact(new net.methanium.veiled.game.schedule.ObservationDelay(intent.actorId(),
                    ((AbilityTarget.PlayerTarget) intent.target()).playerId(), context.session().round()));
                return true;
            });
        AbilityBuilders.requiredNightAction("ballot_thief_choose", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.CONTROL, (context, intent, out) -> {
                var target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                out.causalFact(new net.methanium.veiled.game.meeting.FirstYesVoteRule(intent.actorId(), target,
                    "ballot_thief:" + context.executionId(), "ballot_thief_choose",
                    context.session().round() + 1, 20));
                return true;
            });
        AbilityBuilders.requiredNightAction("auditor_info", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.NOT_FIRST_NIGHT, 1,
            UseResetPolicy.EACH_NIGHT, ActionPolicy.lockedInformation(), DysfunctionPolicy.UNRELIABLE_INFORMATION,
            (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                var votes = new MatchHistoryQueries(context.session().ledger()).votesBy(context.selectedRound(), target);
                out.observe(ObservationRequest.modifiable(intent.actorId(), InformationSubject.player(target),
                    ObservationType.CUSTOM, VoteAuditResult.audit(votes).value(), InformationRecipientPolicy.ALIVE_ONLY,
                    CoreProposedInformationDomains.voteAudit(target, context.selectedRound())));
                return true;
            });
        AbilityBuilders.requiredNightAction("apothecary_info", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1,
            UseResetPolicy.EACH_NIGHT, ActionPolicy.lockedInformation(), DysfunctionPolicy.UNRELIABLE_INFORMATION,
            (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                var victim = context.session().player(target);
                boolean affected = context.session().statuses().find(victim, CoreStatuses.POISONED).isPresent()
                    || context.session().statuses().find(victim, CoreStatuses.DEVOURED).isPresent();
                out.observe(ObservationRequest.modifiable(intent.actorId(), InformationSubject.player(target),
                    ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(affected), InformationRecipientPolicy.ALIVE_ONLY,
                    CoreProposedInformationDomains.apothecary()));
                return true;
            });
        AbilityBuilders.requiredNightAction("infiltrator_info", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1,
            UseResetPolicy.EACH_NIGHT, ActionPolicy.lockedInformation(), DysfunctionPolicy.UNRELIABLE_INFORMATION,
            (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                var players = new MatchHistoryQueries(context.session().ledger())
                    .selectedNightPlayers(context.selectedRound(), target);
                out.observe(ObservationRequest.modifiable(intent.actorId(), InformationSubject.player(target),
                    ObservationType.CUSTOM, InformationValue.players(players), InformationRecipientPolicy.ALIVE_ONLY,
                    CoreProposedInformationDomains.infiltrator(target)));
                return true;
            });
        AbilityBuilders.requiredNightAction("headsman_kill", TargetRules.LIVING_PLAYER,
            TargetSpec.player(true, true), AbilityAvailability.NOT_FIRST_NIGHT, 1,
            UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                boolean nominated = new MatchHistoryQueries(context.session().ledger())
                    .wasNominated(context.selectedRound(), target);
                out.lethal(new LethalAttempt(intent.actorId(), target, "headsman_kill",
                    AttackKind.DEMON_NIGHT_KILL, nominated ? LethalPolicy.UNSTOPPABLE : LethalPolicy.NORMAL));
                return true;
            });
    }

    private static void registerSeatingAndDeathInformation() {
        AbilityBuilders.requiredNightAction("sentinel_info", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ActionPolicy.lockedInformation(), DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
                var target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                var deaths = context.session().ledger().deathsTonight(context.session().round()).stream()
                    .filter(death -> death.victim().equals(target)
                        && death.cause() != net.methanium.veiled.game.DeathCause.EXECUTION).toList();
                if (deaths.isEmpty()) return true;
                var sources = deaths.stream()
                    .flatMap(death -> death.sources().stream()).filter(source -> source.actor() != null)
                    .sorted(java.util.Comparator.comparingInt(source -> context.session().player(source.actor()).seatIndex()))
                    .toList();
                if (sources.isEmpty()) {
                    out.causalFact(new SentinelNoAttributableAttacker(target));
                    return true;
                }
                UUID responsible = sources.getFirst().actor();
                var others = context.session().playersBySeat().stream().map(player -> player.id())
                    .filter(id -> !id.equals(responsible)).toList();
                var names = new java.util.ArrayList<UUID>();
                names.add(responsible);
                if (!others.isEmpty()) names.add(context.session().random().choose(others));
                var result = context.session().random().shuffled(names);
                out.observe(ObservationRequest.modifiable(intent.actorId(), InformationSubject.player(target),
                    ObservationType.CUSTOM, InformationValue.players(result), InformationRecipientPolicy.ALIVE_ONLY,
                    net.methanium.veiled.game.information.InformationDomains.playerList(names.size(), player -> true)));
                return true;
            });
        AbilityBuilders.nightAction("cartographer_info", TargetRules.exactlyLivingPlayers(2, false),
            TargetSpec.exactlyPlayers(2, true, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.NEVER,
            ActionPolicy.lockedInformation(), DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
                var endpoints = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                int distance = context.session().seats().clockwiseDistance(endpoints.get(0), endpoints.get(1));
                var between = context.session().playersBySeat().stream().filter(player -> player.alive())
                    .filter(player -> {
                        int offset = context.session().seats().clockwiseDistance(endpoints.get(0), player.id());
                        return offset > 0 && offset < distance;
                    }).toList();
                int evil = (int) between.stream().filter(player -> context.registration().resolve(player.id()).team()
                    == net.methanium.veiled.game.role.Team.BAD).count();
                out.observe(ObservationRequest.modifiable(intent.actorId(), InformationSubject.players(endpoints),
                    ObservationType.COUNT_RESULT, InformationValue.integer(evil), InformationRecipientPolicy.ALIVE_OR_DEAD,
                    net.methanium.veiled.game.information.RegistrationCountDomains.evilPlayers(intent.actorId(),
                        between.stream().map(player -> player.id()).toList())));
                return true;
            });
    }

    private static void registerReaper() {
        AbilityBuilders.requiredNightAction("reaper_kill", TargetRules.LIVING_PLAYER, TargetSpec.player(true, true),
            context -> context.session().round() > 0 && !context.session().ledger().hadSuccessfulExecution(context.session().round()),
            1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, out) -> {
                out.lethal(new LethalAttempt(intent.actorId(), ((AbilityTarget.PlayerTarget) intent.target()).playerId(),
                    "reaper_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.nightlyEvent("reaper_execution_attack", net.methanium.veiled.game.ability.EventRules.ANY,
            ResolutionStep.PROTECTION_AND_LETHAL, net.methanium.veiled.game.ability.OwnerLifePolicy.ALIVE_ONLY,
            context -> context.session().round() > 0 && context.session().ledger().hadSuccessfulExecution(context.session().round()),
            (context, intent, out) -> {
                var execution = context.session().ledger().lastSuccessfulExecutionInRound(context.selectedRound()).orElseThrow();
                var target = context.session().playersBySeat().stream()
                    .filter(player -> player.alive() && !player.id().equals(intent.actorId()))
                    .filter(player -> !player.id().equals(execution.player()))
                    .filter(player -> player.effectiveTeam() == net.methanium.veiled.game.role.Team.GOOD)
                    .min(java.util.Comparator.comparingInt(player -> context.session().seats()
                        .clockwiseDistance(execution.player(), player.id())));
                target.ifPresent(player -> out.lethal(new LethalAttempt(intent.actorId(), player.id(),
                    "reaper_execution_attack", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL)));
                return true;
            });
    }
}
