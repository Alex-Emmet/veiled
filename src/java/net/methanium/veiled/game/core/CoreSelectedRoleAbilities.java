package net.methanium.veiled.game.core;

import java.util.*;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.*;
import net.methanium.veiled.game.action.*;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.history.AbilityDecisionRecord;
import net.methanium.veiled.game.information.*;
import net.methanium.veiled.game.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.role.*;
import net.methanium.veiled.game.status.StatusLifetime;

public final class CoreSelectedRoleAbilities {
    // Default deny. These abilities have no setup memory, collective action or identity-dependent rules.
    public static final Set<String> BORROWABLE = Set.of("monk_protect", "dreamer_info",
        "chambermaid_info", "apothecary_info", "tracker_info");
    public record PariahNominated(UUID owner, int round) {}
    public record HeirInherited(UUID owner) {}
    private CoreSelectedRoleAbilities() {}

    public static void initialize() {
        information();
        attacks();
        control();
        events();
    }

    private static void information() {
        AbilityBuilders.nightAction("registrar_info", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            context -> context.session().selectedRoles().facts(SelectedRoleState.OncePerMatchUse.class).stream()
                .noneMatch(use -> use.owner().equals(context.actor().id()) && use.abilityId().equals("registrar_info")
                    && !use.instance().equals(context.ability().instanceId())), 1, UseResetPolicy.NEVER, ActionPolicy.lockedInformation(),
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
                UUID target = intent.target().explicitPlayers().getFirst();
                boolean changed = context.session().ledger().roleChanges().stream().anyMatch(change -> change.player().equals(target)
                    && !change.previousRole().equals(change.newRole()));
                out.observe(ObservationRequest.modifiable(intent.actorId(), InformationSubject.player(target), ObservationType.BOOLEAN_RESULT,
                    InformationValue.yesNo(changed), InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.booleans(true, true)));
                return true;
            });
        AbilityBuilders.requiredNightAction("tracker_info", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ActionPolicy.lockedInformation(),
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
                UUID target = intent.target().explicitPlayers().getFirst();
                int count = (int) context.session().ledger().abilityDecisionsInRound(context.selectedRound()).stream()
                    .filter(decision -> decision.kind() == AbilityDecisionRecord.DecisionKind.SELECTED
                        && decision.trigger() == AbilityTrigger.ACTIVE_NIGHT && !decision.actor().equals(target)
                        && decision.target() != null && decision.target().explicitPlayers().contains(target))
                    .map(AbilityDecisionRecord::actor).distinct().count();
                out.observe(ObservationRequest.modifiable(intent.actorId(), InformationSubject.player(target), ObservationType.COUNT_RESULT,
                    InformationValue.integer(count), InformationRecipientPolicy.ALIVE_ONLY,
                    InformationDomains.integerRange(0, context.session().players().size() - 1)));
                return true;
            });
        AbilityBuilders.eventTrigger("groundskeeper_info", AbilityTrigger.ON_MORNING, EventRules.ANY,
            OwnerLifePolicy.ALIVE_ONLY, 1, UseResetPolicy.EACH_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION,
            (context, intent, out) -> {
                int previousDay = context.session().round() - 1;
                int count = (int) context.session().selectedRoles().facts(net.methanium.veiled.game.history.HouseEnteredRecord.class).stream()
                    .filter(entry -> entry.dayRound() == previousDay && entry.owner().equals(intent.actorId())
                        && !entry.visitor().equals(intent.actorId())).map(net.methanium.veiled.game.history.HouseEnteredRecord::visitor).distinct().count();
                out.observe(ObservationRequest.modifiable(intent.actorId(), InformationSubject.none(), ObservationType.COUNT_RESULT,
                    InformationValue.integer(count), InformationRecipientPolicy.ALIVE_ONLY,
                    InformationDomains.integerRange(0, context.session().players().size() - 1)));
                return true;
            });
    }

    public static TargetSpec tribunalSpec(GameSession session, UUID actor, int selectedRound) {
        var execution = session.ledger().lastSuccessfulExecutionInRound(selectedRound);
        var voters = execution.map(value -> SelectedRoleState.yesVoters(session, value).stream()
            .filter(id -> !id.equals(actor) && PublicInformationDomains.aliveBeforeNight(session, id, selectedRound)).toList()).orElse(List.of());
        return TargetSpec.player(true, false).withExcludedPlayers(voters.isEmpty() ? Set.of() : session.players().stream()
            .map(player -> player.id()).filter(id -> !voters.contains(id)).collect(java.util.stream.Collectors.toSet()));
    }

    public static TargetSpec tyrantSpec(GameSession session) {
        int maximum = session.ledger().hadSuccessfulExecution(session.round()) ? 1 : 2;
        return TargetSpec.playerList(1, maximum, true, false);
    }

    private static void attacks() {
        AbilityBuilders.requiredNightAction("tribunal_kill", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            context -> tribunalSpec(context.session(), context.actor().id(), context.session().round()), AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, out) -> {
                UUID target = intent.target().explicitPlayers().getFirst();
                if (tribunalSpec(context.session(), intent.actorId(), context.selectedRound()).excludedPlayers().contains(target)) return false;
                out.lethal(new LethalAttempt(intent.actorId(), target, "tribunal_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.requiredNightAction("marionettist_kill", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, out) -> {
                UUID chosen = intent.target().explicitPlayers().getFirst();
                var selections = context.session().ledger().abilityDecisionsInRound(context.selectedRound()).stream()
                    .filter(decision -> decision.actor().equals(chosen) && decision.trigger() == AbilityTrigger.ACTIVE_NIGHT
                        && decision.kind() == AbilityDecisionRecord.DecisionKind.SELECTED && decision.target() != null)
                    .flatMap(decision -> decision.target().explicitPlayers().stream()).filter(id -> !id.equals(chosen))
                    .collect(java.util.stream.Collectors.toSet());
                UUID victim = context.session().playersBySeat().stream().filter(player -> player.alive() && selections.contains(player.id()))
                    .map(player -> player.id()).findFirst().orElse(chosen);
                out.lethal(new LethalAttempt(intent.actorId(), victim, "marionettist_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.requiredNightAction("tyrant_kill", (context, target) -> target instanceof AbilityTarget.PlayerListTarget list
                && !list.players().isEmpty() && list.players().size() <= tyrantSpec(context.session()).maximumPlayers(),
            TargetSpec.playerList(1, 2, true, false), context -> tyrantSpec(context.session()), AbilityAvailability.NOT_FIRST_NIGHT,
            1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, out) -> {
                for (UUID victim : intent.target().explicitPlayers()) out.lethal(new LethalAttempt(intent.actorId(), victim,
                    "tyrant_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.eventTrigger("vendetta_retaliation", AbilityTrigger.ON_EXECUTION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerExecuted executed
                && executed.executedRole().archetype() == RoleArchetype.ACCOMPLICE,
            OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER, (context, intent, out) -> {
                var execution = ((GameEvent.PlayerExecuted) context.event()).execution();
                String key = execution.deathBatchId() + ":" + execution.player() + ":" + execution.nominationId();
                if (context.session().selectedRoles().facts(SelectedRoleState.Retaliation.class).stream()
                        .anyMatch(previous -> previous.source().equals(intent.actorId()) && previous.executionId().equals(key))) return true;
                var owner = context.player(intent.actorId());
                out.causalFact(new SelectedRoleState.Retaliation(intent.actorId(), key, SelectedRoleState.yesVoters(context.session(), execution),
                    context.session().round(), new LethalAttempt.SourceRole(owner.role().definition().id(), owner.effectiveTeam(), RoleArchetype.ACCOMPLICE)));
                return true;
            });
    }

    private static void control() {
        AbilityBuilders.requiredNightAction("snake_charmer_choose", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL, (context, intent, out) -> {
                UUID target = intent.target().explicitPlayers().getFirst();
                var selected = context.player(target).role().definition();
                if (selected.archetype() == RoleArchetype.INSTIGATOR) out.pairedTransform(new PairedRoleTransformEffect(intent.actorId(),
                    intent.actorId(), context.player(intent.actorId()).role().definition().id(), selected.id(), target, selected.id(), "lunatic", "snake_charmer",
                    context.player(intent.actorId()).roleGeneration(), context.player(target).roleGeneration()));
                return true;
            });
        AbilityBuilders.requiredNightAction("apprentice_choose", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            context -> context.actor().effectiveTeam() == Team.NEUTRAL, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL,
            (context, intent, out) -> {
                Team team = context.player(intent.target().explicitPlayers().getFirst()).effectiveTeam();
                if (team != Team.NEUTRAL) out.changeTeam(new TeamChangeEffect(intent.actorId(), intent.actorId(), team, "apprentice"));
                return true;
            });
        AbilityBuilders.requiredNightAction("misdirector_redirect", TargetRules.exactlyLivingPlayers(2, true), TargetSpec.exactlyPlayers(2, true, true),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL, (context, intent, out) -> {
                var targets = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                out.causalFact(new SelectedRoleState.Redirect(intent.actorId(), targets.get(0), targets.get(1), context.selectedRound() + 1));
                return true;
            });
        AbilityBuilders.requiredNightAction("collector_copy", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL, (context, intent, out) -> {
                out.causalFact(new SelectedRoleState.Collection(intent.actorId(), intent.target().explicitPlayers().getFirst(),
                    context.selectedRound(), context.session().round(), context.executionId()));
                return true;
            });
        AbilityBuilders.requiredNightAction("vigilant_guard", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL, (context, intent, out) -> {
                out.causalFact(new SelectedRoleState.Guard(intent.actorId(), intent.target().explicitPlayers().getFirst(),
                    context.session().round(), context.selectedRound(), context.executionId()));
                return true;
            });
    }

    private static void events() {
        AbilityBuilders.eventTrigger("heir_patron", AbilityTrigger.START_OF_GAME, EventRules.ANY,
            TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false), OwnerLifePolicy.ALIVE_ONLY, TriggerInteraction.PROMPTED,
            PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, ChoiceRequirement.REQUIRED, PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_SKIP,
            DysfunctionPolicy.UNAFFECTED, (context, intent, out) -> {
                if (context.session().selectedRoles().facts(SelectedRoleState.Patron.class).stream().anyMatch(patron -> patron.heir().equals(intent.actorId()))) return false;
                out.causalFact(new SelectedRoleState.Patron(intent.actorId(), intent.target().explicitPlayers().getFirst()));
                return true;
            });
        AbilityBuilders.eventTrigger("heir_inherit", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied died
                && session.selectedRoles().facts(HeirInherited.class).stream().noneMatch(inherited -> inherited.owner().equals(owner.id()))
                && session.selectedRoles().facts(SelectedRoleState.Patron.class).stream()
                    .anyMatch(patron -> patron.heir().equals(owner.id()) && patron.patron().equals(died.player())),
            OwnerLifePolicy.ALIVE_OR_DEAD, 1, UseResetPolicy.NEVER, DysfunctionPolicy.UNAFFECTED, (context, intent, out) -> {
                Team team = ((GameEvent.PlayerDied) context.event()).victimRole().team();
                if (team != Team.NEUTRAL) out.changeTeam(new TeamChangeEffect(intent.actorId(), intent.actorId(), team, "heir"));
                out.causalFact(new HeirInherited(intent.actorId()));
                return true;
            });
        AbilityBuilders.eventTrigger("pariah_nomination", AbilityTrigger.ON_NOMINATION, EventRules.OWNER_NOMINATED,
            OwnerLifePolicy.ALIVE_ONLY, -1, UseResetPolicy.NEVER, (context, intent, out) -> {
                var marker = new PariahNominated(intent.actorId(), context.session().round());
                if (context.session().selectedRoles().facts(PariahNominated.class).contains(marker)) return true;
                var owner = context.player(intent.actorId());
                var neighbours = java.util.stream.Stream.of(context.session().seats().previousAlive(owner), context.session().seats().nextAlive(owner))
                    .filter(player -> player.alive() && !player.id().equals(owner.id())).distinct().toList();
                for (var player : neighbours) out.status(new StatusApplication(owner.id(), player.id(), CoreStatuses.POISONED, 1,
                    new StatusLifetime.EndOfDay(context.session().round() + 1)));
                out.causalFact(marker);
                return true;
            });
        AbilityBuilders.eventTrigger("grudge_nomination", AbilityTrigger.ON_NOMINATION, EventRules.OWNER_NOMINATED,
            OwnerLifePolicy.ALIVE_ONLY, -1, UseResetPolicy.NEVER, (context, intent, out) -> {
                UUID nominator = ((GameEvent.PlayerNominated) context.event()).nominator();
                if (context.registration().resolve(nominator).archetype() == RoleArchetype.VILLAGER)
                    out.causalFact(new SelectedRoleState.Suppression(intent.actorId(), nominator, context.session().round()));
                return true;
            });
        AbilityBuilders.eventTrigger("councillor_veto", AbilityTrigger.ON_EXECUTION_BOARD_FINALIZED,
            (session, owner, ability, event) -> event instanceof GameEvent.ExecutionBoardFinalized finalized
                && finalized.councillor().equals(owner.id()) && !session.meeting().boardOccupants().isEmpty()
                && session.selectedRoles().facts(SelectedRoleState.BoardVeto.class).stream().noneMatch(veto -> veto.councillor().equals(owner.id())),
            (context, target) -> TargetRules.LIVING_PLAYER.valid(context, target) && context.session().meeting().boardOccupants().contains(((AbilityTarget.PlayerTarget) target).playerId()),
            TargetSpec.player(true, true), context -> TargetSpec.player(true, true).withExcludedPlayers(context.session().players().stream()
                .map(player -> player.id()).filter(id -> !context.session().meeting().boardOccupants().contains(id)).collect(java.util.stream.Collectors.toSet())),
            OwnerLifePolicy.ALIVE_ONLY, TriggerInteraction.PROMPTED, PromptVisibility.PRIVATE,
            ActionVisibility.PUBLIC, (context, intent, out) -> {
                UUID target = intent.target().explicitPlayers().getFirst();
                var entry = context.session().meeting().boardEntry(target);
                if (entry == null) return false;
                out.causalFact(new SelectedRoleState.BoardVeto(intent.actorId(), target, entry.nominationId(),
                    net.methanium.veiled.game.history.HistoricalIdentity.from(context.session().player(intent.actorId())),
                    net.methanium.veiled.game.history.HistoricalIdentity.from(context.session().player(target))));
                out.publicNotice(new PublicNoticeEffect("public.veiled.councillor.title", "public.veiled.councillor.veto", context.session().playerName(target)));
                return true;
            });
        AbilityBuilders.eventTrigger("grave_robber_choose", AbilityTrigger.ON_MEETING_END,
            (session, owner, ability, event) -> !copyVictims(session).isEmpty()
                && session.selectedRoles().facts(SelectedRoleState.Borrow.class).stream().noneMatch(grant -> grant.owner().equals(owner.id())),
            (context, target) -> target instanceof AbilityTarget.PlayerTarget player && copyVictims(context.session()).contains(player.playerId()),
            TargetSpec.player(false, false), context -> TargetSpec.player(false, false).withExcludedPlayers(context.session().players().stream()
                .map(player -> player.id()).filter(id -> !copyVictims(context.session()).contains(id)).collect(java.util.stream.Collectors.toSet())),
            OwnerLifePolicy.ALIVE_ONLY, TriggerInteraction.PROMPTED, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE,
            (context, intent, out) -> {
                var execution = context.session().ledger().executions().stream().filter(value -> value.died()
                    && value.round() == context.session().round() && value.player().equals(intent.target().explicitPlayers().getFirst())).findFirst().orElseThrow();
                String roleId = execution.executedRole().roleId();
                String copied = context.session().content().role(roleId).abilityIds().stream().filter(BORROWABLE::contains).sorted().findFirst().orElseThrow();
                out.causalFact(new SelectedRoleState.Borrow(intent.actorId(), roleId, copied, context.session().round()));
                return true;
            });
    }

    public static List<UUID> copyVictims(GameSession session) {
        return session.ledger().executions().stream().filter(execution -> execution.died() && execution.round() == session.round()
            && execution.executedRole().archetype() == RoleArchetype.VILLAGER
            && session.content().role(execution.executedRole().roleId()).abilityIds().stream().anyMatch(BORROWABLE::contains))
            .map(execution -> execution.player()).distinct().toList();
    }
}
