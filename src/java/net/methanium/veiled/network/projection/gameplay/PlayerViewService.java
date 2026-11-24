package net.methanium.veiled.network.projection.gameplay;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.game.mechanics.action.night.CollectiveNightActionService;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityContext;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry;
import net.methanium.veiled.network.view.gameplay.participant.AbilityView;
import net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData;
import net.methanium.veiled.network.view.setup.roster.RosterConfigurationView;
import net.methanium.veiled.network.view.gameplay.participant.BadTeamMemberView;
import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;
import net.methanium.veiled.network.view.gameplay.publicview.MeetingPublicView;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerPublicView;
import net.methanium.veiled.network.view.gameplay.participant.PrivateVoteView;
import net.methanium.veiled.network.view.gameplay.participant.PendingPromptView;
import net.methanium.veiled.network.view.gameplay.participant.ChoiceProgressView;
import net.methanium.veiled.network.view.gameplay.participant.ChoiceViewState;
import net.methanium.veiled.game.mechanics.choice.ChoiceEffectDue;
import net.methanium.veiled.game.mechanics.prompt.PromptAnswer;
import net.methanium.veiled.network.view.recap.GameResultView;
import net.methanium.veiled.network.view.recap.FinalPlayerView;
import net.methanium.veiled.network.view.gameplay.participant.PositionView;
import net.methanium.veiled.network.view.gameplay.publicview.PublicActionView;
import net.methanium.veiled.network.view.gameplay.publicview.RolePublicView;

public final class PlayerViewService {
    private GameSession publicActionSession;
    private int publicActionRevision = -1;
    private List<PublicActionView> publicActions = List.of();
    private final java.util.Map<RoleDefinition, RolePublicView> roleViews = new java.util.HashMap<>();
    private net.methanium.veiled.game.session.state.RoleRuleValues cachedPublicRules;
    private List<String> cachedPublicTargets;
    private net.methanium.veiled.network.view.gameplay.publicview.PublicMatchParametersView cachedPublicParameters;
    public static KnowledgeView knowledgeView(net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry entry) {
        return new KnowledgeView(entry.type(), entry.subject(), entry.value(), entry.source(), entry.round(), entry.phase());
    }

    public static PublicActionView publicActionView(net.methanium.veiled.game.history.action.PublicActionRecord record) {
        return new PublicActionView(record.round(), record.tick(), record.actor(), ActionPresentationRegistry.presentationIdForAbility(record.abilityId()),
            net.methanium.veiled.network.view.gameplay.publicview.PublicActionKind.PLAYER_ACTION, AbilityTargetData.from(record.target()));
    }

    public static net.methanium.veiled.presentation.recap.model.FinalPublicHistory finalPublicHistory(GameSession session) {
        return new net.methanium.veiled.presentation.recap.model.FinalPublicHistory(
            session.ledger().publicActions().stream().map(PlayerViewService::publicActionView).toList(),
            session.publicDeclarations(), session.publicDeathAnnouncements());
    }

    public PlayerGameView build(GameSession session, UUID viewerId) {
        var shared = buildPublic(session, 0);
        return buildPrivate(session, viewerId, 0, shared).combine(shared);
    }

    public net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView buildPublic(GameSession session, long revision) {
        return buildPublic(session, revision, true);
    }

    public net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView buildPublic(GameSession session, long revision,
            boolean includeHistory) {
        if (includeHistory && (publicActionSession != session || publicActionRevision != session.ledger().publicActionRevision())) {
            publicActions = List.copyOf(session.ledger().publicActions().stream().map(PlayerViewService::publicActionView).toList());
            publicActionSession = session;
            publicActionRevision = session.ledger().publicActionRevision();
        }
        List<PlayerPublicView> players = session.players().stream()
            .map(player -> new PlayerPublicView(
                player.id(), session.playerName(player.id()),
                session.presentation().publiclyAlive(player.id()),
                session.handState(player.id()), player.seatIndex()
            )).toList();
        return new net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView(session.matchId().value(), revision, session.currentTick(),
            session.phase(), session.round(), session.meeting().state() == MeetingState.VOTING ? 0 : session.phaseTicksRemaining(),
            players, includeHistory ? publicActions : List.of(),
            rosterConfiguration(session), publicParameters(session),
            new net.methanium.veiled.network.view.gameplay.publicview.TableLayoutView(session.map().playerSlots().size(), session.meeting().executionSlotCount()),
            new MeetingPublicView(session.meeting().state(), session.meeting().currentNominee(), session.meeting().boardOccupants(),
                session.meeting().discussionRemainingTicks(), session.meeting().nominationEndTick()),
            new net.methanium.veiled.network.view.gameplay.participant.ClientTimingView(session.config().eventSplashTicks(),
                session.config().votingPopupTicks()), result(session, includeHistory), includeHistory ? session.publicDeclarations() : List.of(), session.paused(),
            null, null, session.ledger().publicActionMarkers(session.round()), session.resolution().publicProgress());
    }

    public net.methanium.veiled.network.view.gameplay.participant.PrivatePlayerView buildPrivate(GameSession session, UUID viewerId, long revision,
            net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView shared) {
        return buildPrivate(session, viewerId, revision, shared, null);
    }

    public net.methanium.veiled.network.view.gameplay.participant.PrivatePlayerView buildPrivate(GameSession session, UUID viewerId, long revision,
            net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView shared,
            net.methanium.veiled.network.history.HistoryHead knowledgeHead) {
        GamePlayer viewer = session.player(viewerId);
        ClientActionHandles.forSession(session).refresh(session, viewerId);
        RoleDefinition role = viewer.role().apparentDefinition();
        boolean voting = session.meeting().state() == MeetingState.VOTING;
        UUID currentVoter = session.meeting().currentVoter();
        boolean yourVoteTurn = voting && viewerId.equals(currentVoter);
        int nominationsRemaining = session.meeting().nominationsRemaining(viewerId);
        List<UUID> blockedTargets = session.players().stream().map(GamePlayer::id)
            .filter(target -> session.meeting().nominationBlockedByHistory(viewerId, target)).toList();
        boolean earlyEndActive = (session.phase() == MatchPhase.MEETING || session.phase() == MatchPhase.FREE_DAY) && viewer.alive()
            && viewer.connected() && session.meeting().earlyEndVoteActive();
        return new net.methanium.veiled.network.view.gameplay.participant.PrivatePlayerView(
            session.matchId().value(),
            revision,
            shared.revision(),
            session.currentTick(),
            viewer.id(),
            viewer.role().apparentDefinition() == viewer.role().definition()
                ? RoleViewProjector.project(role, viewer.effectiveTeam()) : roleViews.computeIfAbsent(role, RoleViewProjector::project),
            role.winRules().stream().map(value -> value.descriptionTranslationKey()).toList(),
            viewer.alive(),
            session.actions().nightReady(viewer.id()),
            viewer.voting().deadYesVotesRemaining(),
            java.util.stream.Stream.concat(
                viewer.abilities().stream().filter(ability -> ability.definition().actionWindow() != ActionWindow.NONE)
                    .filter(ability -> !ability.definition().id().equals("hydra_consensus") || session.round() > 0
                        && (session.phase() == MatchPhase.NIGHT_SELECTION || session.phase() == MatchPhase.NIGHT_RESOLUTION))
                    .map(ability -> ability(session, viewer, ability)),
                session.collectiveNightActions().viewsFor(viewer.id()).stream().map(decision -> collectiveAbility(session, viewer, decision))).toList(),
            prompts(session, viewer),
            knowledgeHead == null ? viewer.knowledge().entries().stream().map(PlayerViewService::knowledgeView).toList() : List.of(),
            badTeamMembers(session, viewer),
            position(session, viewerId),
            new net.methanium.veiled.network.view.gameplay.participant.NominationView(
                session.phase() == MatchPhase.MEETING && session.meeting().state() == MeetingState.DISCUSSION
                    && session.participation().canNominate(viewer) && nominationsRemaining > 0,
                nominationsRemaining, TargetSpec.publicPlayer(true, true), blockedTargets
            ),
            new net.methanium.veiled.network.view.gameplay.publicview.EarlyEndVoteView(
                earlyEndActive,
                session.meeting().canCallEarlyEnd(viewerId),
                earlyEndActive ? session.meeting().earlyEndVoteRemainingTicks(session.currentTick()) : 0),
            new PrivateVoteView(yourVoteTurn,
                yourVoteTurn ? session.meeting().remainingTicks(session.currentTick()) : 0,
                session.meeting().lockedVoteIntent(viewerId)),
            new net.methanium.veiled.network.view.gameplay.participant.RolePrivateState(privateHitmanContract(session, viewer), privateHitmanCompleted(session, viewer), apparent(session, viewer) && viewer.role().apparentDefinition().id().equals("hunter")
                ? session.apparentRoles().state(viewer.id()).hunterTrophies : viewer.role().definition().id().equals("hunter")
                ? session.memory().getOrDefault(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.HUNTER_TROPHIES, 0) : -1, apparent(session, viewer) && viewer.role().apparentDefinition().id().equals("plaguebearer")
                ? List.copyOf(session.apparentRoles().state(viewer.id()).infected) : viewer.role().definition().id().equals("plaguebearer")
                ? session.playersBySeat().stream().filter(player -> session.statuses()
                    .find(player, net.methanium.veiled.game.content.core.CoreStatuses.PLAGUE_INFECTED).isPresent())
                    .map(GamePlayer::id).toList() : List.of(), hostessNeighbours(session, viewer), apparent(session, viewer) && viewer.role().apparentDefinition().id().equals("adder")
                ? session.apparentRoles().state(viewer.id()).poisoned.entrySet().stream()
                    .filter(entry -> entry.getValue() >= session.round() - 1).map(java.util.Map.Entry::getKey).toList() : viewer.role().definition().id().equals("adder")
                ? session.playersBySeat().stream().filter(player -> player.alive() && player.statuses().stream()
                    .anyMatch(status -> status.definition().equals(net.methanium.veiled.game.content.core.CoreStatuses.POISONED)
                        && status.source().actor().equals(viewerId) && status.source().abilityId().equals("adder_poison")))
                    .map(GamePlayer::id).toList() : List.of(), apparent(session, viewer) && viewer.role().apparentDefinition().id().equals("adder")
                ? session.apparentRoles().state(viewer.id()).poisoned.entrySet().stream()
                    .filter(entry -> entry.getValue() == session.round() - 1).map(java.util.Map.Entry::getKey).toList() : viewer.role().definition().id().equals("adder")
                ? java.util.stream.Stream.concat(
                    session.committedEffects().scheduledLethals().stream()
                        .filter(effect -> effect.source().actor().equals(viewerId)
                            && effect.source().abilityId().equals("adder_poison") && effect.resolveRound() <= session.round())
                        .filter(effect -> session.player(effect.target()).alive()).map(effect -> effect.target()),
                    session.ledger().deathsInRound(session.round()).stream()
                        .filter(death -> !session.presentation().publiclyAlive(death.victim()))
                        .filter(death -> death.sources().stream().anyMatch(source -> viewerId.equals(source.actor())
                            && source.abilityId().equals("adder_poison")))
                        .map(net.methanium.veiled.game.mechanics.death.model.DeathRecord::victim))
                    .distinct().toList() : List.of(), LunaticViewProjector.forSession(session).decisionsFor(session, viewerId), session.lunaticObservations().presentedLunaticPlayersFor(viewerId)), knowledgeHead);
    }

    private List<UUID> hostessNeighbours(GameSession session, GamePlayer viewer) {
        if (!viewer.alive() || !viewer.role().definition().id().equals("hostess")) return List.of();
        java.util.function.Predicate<GamePlayer> publiclyAlive = player ->
            session.presentation().publiclyAlive(player.id());
        var previous = session.seats().previousMatching(viewer, publiclyAlive);
        var next = session.seats().nextMatching(viewer, publiclyAlive);
        return java.util.stream.Stream.of(previous.id(), next.id()).filter(id -> !id.equals(viewer.id())).distinct().toList();
    }

    private net.methanium.veiled.network.view.gameplay.publicview.PublicMatchParametersView publicParameters(GameSession session) {
        var parameters = session.matchParameters();
        var rules = parameters.roleRules();
        boolean publicHitmanTargets = rules.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_PUBLIC_TARGET_LIST);
        List<String> targets = List.of();
        /*
         * Deliberate public information:
         * if Hitman is possible and the configured contract is public, expose
         * the generated contract even when no Hitman was selected.
         *
         * The contract is generated from actual Villager/Burdener roles and is
         * therefore allowed to reveal those roles. Do not narrow this check to
         * the actual roster.
         */
        if (publicHitmanTargets && session.possibleRoleIds().contains("hitman")) {
            targets = session.memory().get(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.HITMAN_CONTRACT)
                .orElseThrow(() -> new IllegalStateException("Public Hitman contract was not initialized"))
                .targetRoleIds();
        }
        if (cachedPublicParameters != null && rules.equals(cachedPublicRules) && targets.equals(cachedPublicTargets))
            return cachedPublicParameters;
        cachedPublicParameters = new net.methanium.veiled.network.view.gameplay.publicview.PublicMatchParametersView(
            net.methanium.veiled.network.projection.reference.PublicRuleProjector.project(net.methanium.veiled.game.content.core.roles.policies.CoreRolePublicRules.resolve(rules)), targets);
        cachedPublicRules = rules;
        cachedPublicTargets = targets;
        return cachedPublicParameters;
    }

    private List<String> privateHitmanContract(GameSession session, GamePlayer viewer) {
        if (!viewer.role().apparentDefinition().id().equals("hitman")) return List.of();
        return session.memory().get(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.HITMAN_CONTRACT)
            .map(net.methanium.veiled.game.content.core.roles.state.HitmanContract::targetRoleIds).orElse(List.of());
    }

    private List<String> privateHitmanCompleted(GameSession session, GamePlayer viewer) {
        if (!viewer.role().apparentDefinition().id().equals("hitman")) return List.of();
        if (!session.matchParameters().roleRules().get(
                net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_SHOW_PROGRESS)) return List.of();
        if (apparent(session, viewer)) return List.copyOf(session.apparentRoles().state(viewer.id()).completedContracts);
        return session.memory().get(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.HITMAN_CONTRACT)
            .map(contract -> contract.completedRoleIds().stream().sorted().toList()).orElse(List.of());
    }

    private List<BadTeamMemberView> badTeamMembers(GameSession session, GamePlayer viewer) {
        if (session.selectedRoles().actual(viewer.id(), "lunatic")) {
            var team = session.apparentRoles().state(viewer.id()).perceivedTeam;
            return session.playersBySeat().stream().filter(player -> team.containsKey(player.id()))
                .map(player -> new BadTeamMemberView(player.id(), team.get(player.id()))).toList();
        }
        if (viewer.effectiveTeam() != Team.BAD) {
            return List.of();
        }

        return session.playersBySeat().stream()
            .filter(player -> player.role() != null)
            .filter(player -> player.effectiveTeam() == Team.BAD)
            .map(player -> new BadTeamMemberView(
                player.id(),
                net.methanium.veiled.game.content.role.definition.RoleFamilies.GOON.contains(player.role().definition().id())
                    ? net.methanium.veiled.game.content.role.definition.RoleArchetype.ACCOMPLICE : player.role().definition().archetype()
            ))
            .toList();
    }

    private boolean apparent(GameSession session, GamePlayer player) { return session.selectedRoles().actual(player.id(), "lunatic"); }

    private GameResultView result(GameSession session, boolean includeHistory) {
        var outcome = session.outcome();
        if (outcome == null) return null;
        return new GameResultView(outcome.winningTeam().name(), outcome.ruleId(), outcome.reasonTranslationKey(),
            session.playersBySeat().stream().map(player -> new FinalPlayerView(
                player.id(), session.playerName(player.id()), player.role().startingDefinition().id(),
                player.role().definition().id(), player.alive())).toList(),
            includeHistory ? session.publicDeathAnnouncements() : List.of(),
            includeHistory ? session.publicDeclarations() : List.of());
    }

    private AbilityView ability(GameSession session, GamePlayer viewer, AbilityInstance ability) {
        TargetSpec targetSpec = ability.definition().effectiveTargetSpec(
            new TargetSpecContext(session, viewer, ability));
        var decision = session.actions().decisionSnapshot(viewer, ability);
        AbilityTarget selected = decision.selectedTarget().orElse(null);
        NightDecisionState decisionState = decision.state();
        boolean selectionLocked = decision.locked();
        boolean manual = ability.definition().actionWindow() != ActionWindow.NONE;
        boolean available = !session.paused() && session.resolution().stable()
            && session.actions().manualSelectionAvailable(viewer, ability);
        var presentation = ActionPresentationRegistry.forAbility(ability.definition().id());
        var display = ability.definition();
        return new AbilityView(
            ClientActionHandles.forSession(session).bindAbility(session, viewer.id(), ability), display.id(),
            display.nameTranslationKey(),
            session.selectedRoles().borrowed(ability) ? "ability.veiled.grave_robber.borrowed.description" : display.descriptionTranslationKey(),
            presentation.id(), ability.usesRemaining(), targetSpec,
            selected == null ? null : AbilityTargetData.from(selected),
            ability.definition().choiceRequirement(),
            decisionState,
            selectionLocked, manual, available, session.actions().autoPassSecondsRemaining(ability.instanceId()), display.concepts()
        );
    }

    private AbilityView collectiveAbility(GameSession session, GamePlayer viewer, CollectiveNightActionService.CollectiveDecisionView decision) {
        return new AbilityView(ClientActionHandles.forSession(session).bindCollective(session, viewer.id(), decision.instanceId()), "hydra_consensus", "ability.veiled.hydra_consensus.name",
            "ability.veiled.hydra_consensus.description", ActionPresentationRegistry.KILL, 1,
            CollectiveNightActionService.HYDRA_TARGETS,
            decision.target() == null ? null : AbilityTargetData.from(decision.target()),
            ChoiceRequirement.REQUIRED, decision.state(), decision.locked(), true,
            !session.paused() && session.resolution().stable() && decision.available(), 0, CollectiveNightActionService.HYDRA_CONCEPTS);
    }

    private List<PendingPromptView> prompts(GameSession session, GamePlayer viewer) {
        var result = new java.util.ArrayList<>(session.prompts().pending().stream()
            .filter(prompt -> session.player(prompt.player()).roleGeneration() == prompt.ownerRoleGeneration())
            .filter(prompt -> prompt.player().equals(viewer.id())
                || prompt.visibility() == net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility.PUBLIC)
            .map(prompt -> {
                AbilityInstance ability = session.findAbility(session.player(prompt.player()), prompt.abilityInstance());
                boolean ownPrompt = prompt.player().equals(viewer.id());
                boolean answerable = session.prompts().canAnswer(viewer.id(), prompt.promptId());
                boolean hydra = prompt.route() == net.methanium.veiled.game.mechanics.prompt.PromptRoute.HYDRA_HOLDER_HANDOFF;
                return new PendingPromptView(ClientActionHandles.forSession(session).prompt(viewer.id(), prompt.promptId()), prompt.player(),
                    ownPrompt ? hydra ? "hydra_consensus" : ability.definition().id() : null,
                    ownPrompt ? hydra ? "ability.veiled.hydra_consensus.name" : ability.definition().nameTranslationKey() : null,
                    ownPrompt ? hydra ? "ability.veiled.hydra_consensus.description" : ability.definition().descriptionTranslationKey() : null,
                    ownPrompt ? hydra ? ActionPresentationRegistry.KILL : ActionPresentationRegistry.forAbility(ability.definition().id()).id() : null,
                    prompt.targetSpec(), prompt.visibility(), hydra ? ChoiceRequirement.REQUIRED : ability.definition().choiceRequirement(), prompt.timeoutTick(),
                    answerable, !ownPrompt ? java.util.Set.of() : hydra ? CollectiveNightActionService.HYDRA_CONCEPTS : ability.definition().concepts());
            }).toList());
        session.choices().pending().stream().filter(choice -> session.choices().visibleTo(viewer.id(), choice.id())).forEach(choice -> {
            var definition = choice.capability().definition();
            var state = switch (choice.state()) {
                case OPEN -> ChoiceViewState.AWAITING_INPUT;
                case READY -> ChoiceViewState.ACCEPTED;
                case RESOLVING -> ChoiceViewState.RESOLVING;
                case RESOLVED -> throw new IllegalStateException("Resolved choice is not visible");
            };
            var target = choice.answer() instanceof PromptAnswer.Target accepted ? AbilityTargetData.from(accepted.value()) : null;
            String timing = switch (choice.timing().effectDue()) {
                case ChoiceEffectDue.AtBoundary ignored -> "gui.veiled.choice.before_night_actions";
                case ChoiceEffectDue.InCascade ignored -> "gui.veiled.choice.in_current_cascade";
                case ChoiceEffectDue.AtOccurrence ignored -> "gui.veiled.choice.at_scheduled_phase";
                case ChoiceEffectDue.OnAcceptance ignored -> "gui.veiled.choice.on_acceptance";
            };
            result.add(new PendingPromptView(ClientActionHandles.forSession(session).prompt(viewer.id(), choice.id()), choice.owner(),
                definition.id(), definition.nameTranslationKey(), definition.descriptionTranslationKey(),
                ActionPresentationRegistry.forAbility(definition.id()).id(), choice.input().targetSpec(),
                net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility.PRIVATE, definition.choiceRequirement(), choice.input().timeoutTick(),
                session.choices().canAnswer(viewer.id(), choice.id(), session.currentTick()), definition.concepts(),
                new ChoiceProgressView(state, target, timing, ChoiceDeadlineProjector.project(session, choice))));
        });
        return List.copyOf(result);
    }

    private RosterConfigurationView rosterConfiguration(GameSession session) {
        var counts = session.publicRosterCounts();
        return new RosterConfigurationView(
            counts.villagers(), counts.burdeners(), counts.accomplices(), counts.instigators(), counts.neutrals()
        );
    }

    private PositionView position(GameSession session, UUID playerId) {
        var assignment = session.positionFor(playerId);
        if (assignment == null) return null;
        var region = assignment.target();
        var transition = session.positionController().transition(playerId);
        return new PositionView(
            assignment.kind(), session.host().runtimeWorldId(), region.x(), region.y(), region.z(),
            region.radius(), transition == null ? 0 : Math.max(0, transition.deadlineTick() - session.currentTick()),
            session.positionController().atAssignment(playerId)
        );
    }
}
