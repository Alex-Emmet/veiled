package net.methanium.veiled.network;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.action.NightDecisionState;
import net.methanium.veiled.game.action.CollectiveNightActionService;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityAvailabilityContext;
import net.methanium.veiled.game.ability.ActionWindow;
import net.methanium.veiled.game.ability.ActionWindowRules;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.TargetSpecContext;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.status.StatusFlag;
import net.methanium.veiled.game.presentation.ActionPresentationRegistry;
import net.methanium.veiled.network.view.AbilityView;
import net.methanium.veiled.network.view.AbilityTargetData;
import net.methanium.veiled.network.view.RosterConfigurationView;
import net.methanium.veiled.network.view.BadTeamMemberView;
import net.methanium.veiled.network.view.KnowledgeView;
import net.methanium.veiled.network.view.MeetingPublicView;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.PlayerPublicView;
import net.methanium.veiled.network.view.PrivateVoteView;
import net.methanium.veiled.network.view.PendingPromptView;
import net.methanium.veiled.network.view.GameResultView;
import net.methanium.veiled.network.view.FinalPlayerView;
import net.methanium.veiled.network.view.PositionView;
import net.methanium.veiled.network.view.PublicActionView;
import net.methanium.veiled.network.view.RolePublicView;

public final class PlayerViewService {
    private GameSession publicActionSession;
    private int publicActionRevision = -1;
    private List<PublicActionView> publicActions = List.of();
    private final java.util.Map<RoleDefinition, RolePublicView> roleViews = new java.util.HashMap<>();
    private net.methanium.veiled.game.RoleRuleValues cachedPublicRules;
    private List<String> cachedPublicTargets;
    private net.methanium.veiled.network.view.PublicMatchParametersView cachedPublicParameters;
    public PlayerGameView build(GameSession session, UUID viewerId) {
        var shared = buildPublic(session, 0);
        return buildPrivate(session, viewerId, 0, shared).combine(shared);
    }

    public net.methanium.veiled.network.view.PublicMatchView buildPublic(GameSession session, long revision) {
        if (publicActionSession != session || publicActionRevision != session.ledger().publicActionRevision()) {
            publicActions = List.copyOf(session.ledger().publicActions().stream().map(record -> new PublicActionView(
                record.round(), record.tick(), record.actor(), ActionPresentationRegistry.presentationIdForAbility(record.abilityId()),
                net.methanium.veiled.network.view.PublicActionKind.PLAYER_ACTION, AbilityTargetData.from(record.target()))).toList());
            publicActionSession = session;
            publicActionRevision = session.ledger().publicActionRevision();
        }
        List<PlayerPublicView> players = session.players().stream()
            .map(player -> new PlayerPublicView(
                player.id(), session.playerName(player.id()),
                session.presentation().publiclyAlive(player.id()),
                session.handState(player.id()), player.seatIndex()
            )).toList();
        return new net.methanium.veiled.network.view.PublicMatchView(session.matchId().value(), revision, session.currentTick(),
            session.phase(), session.round(), session.meeting().state() == MeetingState.VOTING ? 0 : session.phaseTicksRemaining(),
            players, publicActions,
            rosterConfiguration(session), publicParameters(session),
            new net.methanium.veiled.network.view.TableLayoutView(session.map().playerSlots().size(), session.meeting().executionSlotCount()),
            new MeetingPublicView(session.meeting().state(), session.meeting().currentNominee(), session.meeting().boardOccupants(),
                session.meeting().discussionRemainingTicks(), session.meeting().nominationEndTick()),
            new net.methanium.veiled.network.view.ClientTimingView(session.config().eventSplashTicks(),
                session.config().votingPopupTicks()), result(session), session.publicDeclarations());
    }

    public net.methanium.veiled.network.view.PrivatePlayerView buildPrivate(GameSession session, UUID viewerId, long revision,
            net.methanium.veiled.network.view.PublicMatchView shared) {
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
        return new net.methanium.veiled.network.view.PrivatePlayerView(
            session.matchId().value(),
            revision, shared.revision(), session.currentTick(),
            viewer.id(),
            viewer.role().apparentDefinition() == viewer.role().definition()
                ? RoleViewProjector.project(role, viewer.effectiveTeam()) : roleViews.computeIfAbsent(role, RoleViewProjector::project),
            role.winRules().stream().map(value -> value.descriptionTranslationKey()).toList(),
            viewer.alive(), session.actions().nightReady(viewer.id()),
            viewer.voting().deadYesVotesRemaining(),
            java.util.stream.Stream.concat(
                viewer.abilities().stream().filter(ability -> ability.definition().actionWindow() != ActionWindow.NONE)
                    .filter(ability -> !ability.definition().id().equals("hydra_consensus") || session.round() > 0
                        && (session.phase() == MatchPhase.NIGHT_SELECTION || session.phase() == MatchPhase.NIGHT_RESOLUTION))
                    .map(ability -> ability(session, viewer, ability)),
                session.collectiveNightActions().viewsFor(viewer.id()).stream().map(decision -> collectiveAbility(session, viewer, decision))).toList(),
            prompts(session, viewer),
            viewer.knowledge().entries().stream().map(entry -> new KnowledgeView(
                entry.type(), entry.subject(), entry.value(), entry.source(), entry.round(), entry.phase()
            )).toList(),
            badTeamMembers(session, viewer),
            position(session, viewerId),
            new net.methanium.veiled.network.view.NominationView(
                session.phase() == MatchPhase.MEETING && session.meeting().state() == MeetingState.DISCUSSION
                    && session.participation().canNominate(viewer) && nominationsRemaining > 0,
                nominationsRemaining, TargetSpec.publicPlayer(true, true), blockedTargets
            ),
            new net.methanium.veiled.network.view.EarlyEndVoteView(
                earlyEndActive,
                session.meeting().canCallEarlyEnd(viewerId),
                earlyEndActive ? session.meeting().earlyEndVoteRemainingTicks(session.currentTick()) : 0),
            new PrivateVoteView(yourVoteTurn,
                yourVoteTurn ? session.meeting().remainingTicks(session.currentTick()) : 0,
                session.meeting().lockedVoteIntent(viewerId)),
            privateHitmanContract(session, viewer),
            privateHitmanCompleted(session, viewer),
            apparent(session, viewer) && viewer.role().apparentDefinition().id().equals("hunter")
                ? session.apparentRoles().state(viewer.id()).hunterTrophies : viewer.role().definition().id().equals("hunter")
                ? session.memory().getOrDefault(net.methanium.veiled.game.core.CoreMemoryKeys.HUNTER_TROPHIES, 0) : -1,
            apparent(session, viewer) && viewer.role().apparentDefinition().id().equals("plaguebearer")
                ? List.copyOf(session.apparentRoles().state(viewer.id()).infected) : viewer.role().definition().id().equals("plaguebearer")
                ? session.playersBySeat().stream().filter(player -> session.statuses()
                    .find(player, net.methanium.veiled.game.core.CoreStatuses.PLAGUE_INFECTED).isPresent())
                    .map(GamePlayer::id).toList() : List.of(),
            hostessNeighbours(session, viewer),
            apparent(session, viewer) && viewer.role().apparentDefinition().id().equals("adder")
                ? session.apparentRoles().state(viewer.id()).poisoned.entrySet().stream()
                    .filter(entry -> entry.getValue() >= session.round() - 1).map(java.util.Map.Entry::getKey).toList() : viewer.role().definition().id().equals("adder")
                ? session.playersBySeat().stream().filter(player -> player.alive() && player.statuses().stream()
                    .anyMatch(status -> status.definition().equals(net.methanium.veiled.game.core.CoreStatuses.POISONED)
                        && status.source().actor().equals(viewerId) && status.source().abilityId().equals("adder_poison")))
                    .map(GamePlayer::id).toList() : List.of(),
            apparent(session, viewer) && viewer.role().apparentDefinition().id().equals("adder")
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
                        .map(net.methanium.veiled.game.death.DeathRecord::victim))
                    .distinct().toList() : List.of(),
            LunaticViewProjector.forSession(session).decisionsFor(session, viewerId),
            session.lunaticObservations().knownIdentityPlayersFor(viewerId),
            new net.methanium.veiled.network.view.NightResponseView(session.nightResponses().confirmation(viewerId).required(),
                session.nightResponses().confirmation(viewerId).revision(), session.nightResponses().confirmation(viewerId).confirmed())
        );
    }

    private List<UUID> hostessNeighbours(GameSession session, GamePlayer viewer) {
        if (!viewer.alive() || !viewer.role().definition().id().equals("hostess")) return List.of();
        var previous = session.seats().previousAlive(viewer);
        var next = session.seats().nextAlive(viewer);
        // Show the passive ability's neighbours, not whether their hidden roles allow protection.
        return java.util.stream.Stream.of(previous.id(), next.id()).filter(id -> !id.equals(viewer.id())).distinct().toList();
    }

    private net.methanium.veiled.network.view.PublicMatchParametersView publicParameters(GameSession session) {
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
            targets = session.memory().get(net.methanium.veiled.game.core.CoreMemoryKeys.HITMAN_CONTRACT)
                .orElseThrow(() -> new IllegalStateException("Public Hitman contract was not initialized"))
                .targetRoleIds();
        }
        if (cachedPublicParameters != null && rules.equals(cachedPublicRules) && targets.equals(cachedPublicTargets))
            return cachedPublicParameters;
        cachedPublicParameters = new net.methanium.veiled.network.view.PublicMatchParametersView(
            net.methanium.veiled.game.core.CoreRolePublicRules.resolve(rules), targets);
        cachedPublicRules = rules;
        cachedPublicTargets = targets;
        return cachedPublicParameters;
    }

    private List<String> privateHitmanContract(GameSession session, GamePlayer viewer) {
        if (!viewer.role().apparentDefinition().id().equals("hitman")) return List.of();
        return session.memory().get(net.methanium.veiled.game.core.CoreMemoryKeys.HITMAN_CONTRACT)
            .map(net.methanium.veiled.game.core.HitmanContract::targetRoleIds).orElse(List.of());
    }

    private List<String> privateHitmanCompleted(GameSession session, GamePlayer viewer) {
        if (!viewer.role().apparentDefinition().id().equals("hitman")) return List.of();
        if (!session.matchParameters().roleRules().get(
                net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_SHOW_PROGRESS)) return List.of();
        if (apparent(session, viewer)) return List.copyOf(session.apparentRoles().state(viewer.id()).completedContracts);
        return session.memory().get(net.methanium.veiled.game.core.CoreMemoryKeys.HITMAN_CONTRACT)
            .map(contract -> contract.completedRoleIds().stream().sorted().toList()).orElse(List.of());
    }

    private List<BadTeamMemberView> badTeamMembers(GameSession session, GamePlayer viewer) {
        if (session.selectedRoles().actual(viewer.id(), "lunatic")) return session.playersBySeat().stream()
            .filter(player -> player.id().equals(viewer.id()) || net.methanium.veiled.game.role.PerceivedTeamPolicy.isRevealedAccomplice(player))
            .map(GamePlayer::id)
            .map(id -> new BadTeamMemberView(id, id.equals(viewer.id())
                ? net.methanium.veiled.game.role.RoleArchetype.INSTIGATOR : net.methanium.veiled.game.role.RoleArchetype.ACCOMPLICE)).toList();
        if (viewer.effectiveTeam() != Team.BAD) {
            return List.of();
        }

        return session.playersBySeat().stream()
            .filter(player -> player.role() != null)
            .filter(player -> player.effectiveTeam() == Team.BAD)
            .map(player -> new BadTeamMemberView(
                player.id(),
                net.methanium.veiled.game.role.RoleFamilies.GOON.contains(player.role().definition().id())
                    ? net.methanium.veiled.game.role.RoleArchetype.ACCOMPLICE : player.role().definition().archetype()
            ))
            .toList();
    }

    private boolean apparent(GameSession session, GamePlayer player) { return session.selectedRoles().actual(player.id(), "lunatic"); }

    private GameResultView result(GameSession session) {
        var outcome = session.outcome();
        if (outcome == null) return null;
        return new GameResultView(outcome.winningTeam().name(), outcome.ruleId(), outcome.reasonTranslationKey(),
            session.playersBySeat().stream().map(player -> new FinalPlayerView(
                player.id(), session.playerName(player.id()), player.role().startingDefinition().id(),
                player.role().definition().id(), player.alive())).toList(), session.publicDeathAnnouncements(), session.publicDeclarations());
    }

    private AbilityView ability(GameSession session, GamePlayer viewer, AbilityInstance ability) {
        TargetSpec targetSpec = ability.definition().effectiveTargetSpec(
            new TargetSpecContext(session, viewer, ability));
        AbilityTarget selected = session.actions().selectedTarget(viewer.id(), ability.instanceId());
        NightDecisionState decisionState = session.actions().nightDecisionState(viewer, ability);
        boolean manual = ability.definition().actionWindow() != ActionWindow.NONE;
        boolean selectionLocked = ability.definition().actionWindow() == ActionWindow.NIGHT
            && session.actions().nightSelectionLocked(viewer.id());
        boolean editingExisting = selected != null && !selectionLocked;
        boolean available = manual && (ability.hasUses() || editingExisting)
            && (ability.nature() == net.methanium.veiled.game.ability.AbilityNature.APPARENT
                || net.methanium.veiled.game.role.synergy.RoleCapabilities.teamAllows(viewer, ability))
            && session.selectedRoles().grantAvailable(ability)
            && !net.methanium.veiled.game.core.CoreProposedCommitments.replacedNightAttack(session, viewer, ability)
            && lifeAllowed(viewer, ability.definition().ownerLifePolicy())
            && ActionWindowRules.allows(session, ability.definition().actionWindow())
            && !selectionLocked
            && !session.statuses().hasFlag(viewer, StatusFlag.BLOCK_ACTIVE_ABILITIES)
            && ability.definition().availabilityRule().available(
                new AbilityAvailabilityContext(session, viewer, ability, null));
        var presentation = ActionPresentationRegistry.forAbility(ability.definition().id());
        var display = ability.definition();
        return new AbilityView(
            ClientActionHandles.forSession(session).bind(viewer.id(), viewer.role().apparentDefinition().id(), display.id(),
                ability.instanceId(), viewer.roleGeneration()), display.id(),
            display.nameTranslationKey(),
            session.selectedRoles().borrowed(ability) ? "ability.veiled.grave_robber.borrowed.description" : display.descriptionTranslationKey(),
            presentation.id(), ability.usesRemaining(), targetSpec,
            selected == null ? null : AbilityTargetData.from(selected),
            ability.definition().choiceRequirement(),
            decisionState,
            selectionLocked, manual, available, session.actions().autoPassSecondsRemaining(ability.instanceId())
        );
    }

    private AbilityView collectiveAbility(GameSession session, GamePlayer viewer, CollectiveNightActionService.CollectiveDecisionView decision) {
        return new AbilityView(ClientActionHandles.forSession(session).bind(viewer.id(), viewer.role().apparentDefinition().id(),
            "hydra_consensus", decision.instanceId(), viewer.roleGeneration()), "hydra_consensus", "ability.veiled.hydra_consensus.name",
            "ability.veiled.hydra_consensus.description", ActionPresentationRegistry.KILL, 1,
            CollectiveNightActionService.HYDRA_TARGETS,
            decision.target() == null ? null : AbilityTargetData.from(decision.target()),
            ChoiceRequirement.REQUIRED, decision.state(), decision.locked(), true,
            decision.available());
    }

    private List<PendingPromptView> prompts(GameSession session, GamePlayer viewer) {
        var result = new java.util.ArrayList<>(session.prompts().pending().stream()
            .filter(prompt -> session.player(prompt.player()).roleGeneration() == prompt.ownerRoleGeneration())
            .filter(prompt -> prompt.player().equals(viewer.id())
                || prompt.visibility() == net.methanium.veiled.game.ability.PromptVisibility.PUBLIC)
            .map(prompt -> {
                AbilityInstance ability = session.findAbility(session.player(prompt.player()), prompt.abilityInstance());
                boolean ownPrompt = prompt.player().equals(viewer.id());
                boolean answerable = ownPrompt
                    && !session.prompts().hasAnswer(prompt.promptId());
                boolean hydra = prompt.route() == net.methanium.veiled.game.prompt.PromptRoute.HYDRA_HOLDER_HANDOFF;
                return new PendingPromptView(ClientActionHandles.forSession(session).prompt(prompt.promptId()), prompt.player(),
                    ownPrompt ? hydra ? "hydra_consensus" : ability.definition().id() : null,
                    ownPrompt ? hydra ? "ability.veiled.hydra_consensus.name" : ability.definition().nameTranslationKey() : null,
                    ownPrompt ? hydra ? "ability.veiled.hydra_consensus.description" : ability.definition().descriptionTranslationKey() : null,
                    ownPrompt ? hydra ? ActionPresentationRegistry.KILL : ActionPresentationRegistry.forAbility(ability.definition().id()).id() : null,
                    prompt.targetSpec(), prompt.visibility(), hydra ? ChoiceRequirement.REQUIRED : ability.definition().choiceRequirement(), prompt.timeoutTick(),
                    answerable);
            }).toList());
        session.choices().pending().stream().filter(choice -> choice.owner().equals(viewer.id())
                && session.phase() != MatchPhase.GAME_END).forEach(choice -> {
            var definition = choice.capability().definition();
            result.add(new PendingPromptView(ClientActionHandles.forSession(session).prompt(choice.id()), choice.owner(),
                definition.id(), definition.nameTranslationKey(), definition.descriptionTranslationKey(),
                ActionPresentationRegistry.forAbility(definition.id()).id(), choice.input().targetSpec(),
                net.methanium.veiled.game.ability.PromptVisibility.PRIVATE, definition.choiceRequirement(), Long.MAX_VALUE,
                choice.state() == net.methanium.veiled.game.choice.DeferredChoiceService.State.OPEN && !session.choices().boundaryClosed()));
        });
        return List.copyOf(result);
    }

    private boolean lifeAllowed(GamePlayer player, OwnerLifePolicy policy) {
        return switch (policy) {
            case ALIVE_ONLY -> player.alive();
            case DEAD_ONLY -> !player.alive();
            case ALIVE_OR_DEAD -> true;
            case ON_DEATH_ONLY -> false;
        };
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
