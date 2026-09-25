package net.methanium.veiled.network;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityAvailabilityContext;
import net.methanium.veiled.game.ability.ActionWindow;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.TargetSpecContext;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.status.StatusFlag;
import net.methanium.veiled.game.presentation.ActionPresentationRegistry;
import net.methanium.veiled.network.view.AbilityView;
import net.methanium.veiled.network.view.AbilityTargetData;
import net.methanium.veiled.network.view.ArchetypePresetView;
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
import net.methanium.veiled.network.view.RoleGuideEntryView;
import net.methanium.veiled.network.view.RoleGuideCategory;
import net.methanium.veiled.game.information.InformationValueType;
<<<<<<< HEAD
=======
import net.methanium.veiled.game.information.ObservationType;
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac

public final class PlayerViewService {
    public PlayerGameView build(GameSession session, UUID viewerId) {
        GamePlayer viewer = session.player(viewerId);
        List<PlayerPublicView> players = session.players().stream()
            .map(player -> new PlayerPublicView(
                player.id(), session.playerName(player.id()),
                player.id().equals(viewerId)
                    ? player.alive()
                    : session.presentation().publiclyAlive(player.id()),
                session.handState(player.id()), player.seatIndex()
            )).toList();

        RoleDefinition role = viewer.role().apparentDefinition();
        boolean voting = session.meeting().state() == MeetingState.VOTING;
        UUID currentVoter = session.meeting().currentVoter();
        boolean yourVoteTurn = voting && viewerId.equals(currentVoter);
        long publicTicksRemaining = voting ? 0 : session.phaseTicksRemaining();
        return new PlayerGameView(
            session.matchId().value(),
            viewer.id(),
            session.phase(), session.round(), publicTicksRemaining,
            role.id(), role.nameTranslationKey(), role.descriptionTranslationKey(), role.team().name(),
            role.archetype().name(), role.scores().complexity(), role.scores().stability(),
            role.scores().mimicry(), role.winRules().stream().map(value -> value.descriptionTranslationKey()).toList(),
            viewer.alive(), session.actions().nightComplete(viewer), viewer.voting().deadYesVotesRemaining(),
            viewer.abilities().stream().map(ability -> ability(session, viewer, ability)).toList(),
            prompts(session, viewer),
            viewer.knowledge().entries().stream().map(entry -> new KnowledgeView(
                entry.type(), entry.targetPlayer(), entry.value(), entry.source(), entry.round(), entry.phase()
            )).toList(),
            players,
            session.ledger().publicActions().stream().map(record -> new PublicActionView(
                record.round(), record.tick(), record.actor(),
                net.methanium.veiled.network.view.PublicActionKind.PLAYER_ACTION,
                AbilityTargetData.from(record.target())
            )).toList(),
            preset(session.publicPreset(), session.players().size()),
<<<<<<< HEAD
            session.content().possibleRoleIds(session.publicPreset()).stream()
                .map(session.content()::role)
                .map(value -> new RolePublicView(value.id(), value.nameTranslationKey(),
                    value.descriptionTranslationKey(), value.team().name(), value.archetype().name(), value.scores().complexity(),
                    value.scores().stability(), value.scores().mimicry()))
                .toList(),
=======
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
            roleGuide(session, viewer, role.id()),
            position(session, viewerId),
            new net.methanium.veiled.network.view.TableLayoutView(
                session.map().playerSlots().size(),
                session.meeting().executionSlotCount()
            ),
            new MeetingPublicView(
                session.meeting().state(),
                session.meeting().currentNominee(),
                session.meeting().boardOccupants(),
                session.meeting().discussionRemainingTicks(),
                session.meeting().nominationEndTick()
            ),
            yourVoteTurn
                ? new PrivateVoteView(
                    true,
                    session.meeting().remainingTicks(session.currentTick())
                )
                : PrivateVoteView.inactive(),
            result(session)
        );
    }

    private List<RoleGuideEntryView> roleGuide(GameSession session, GamePlayer viewer, String ownRoleId) {
<<<<<<< HEAD
        java.util.Set<String> grimoire = latestGrimoireRoleIds(viewer);
        java.util.Set<String> possible = session.content().possibleRoleIds(session.publicPreset());
        return session.content().allRoles().stream().map(role -> {
            RoleGuideCategory category = grimoire.contains(role.id())
                ? RoleGuideCategory.GRIMOIRE
                : possible.contains(role.id()) ? RoleGuideCategory.POSSIBLE : RoleGuideCategory.EXISTING;
            RolePublicView roleView = new RolePublicView(role.id(), role.nameTranslationKey(),
                role.descriptionTranslationKey(), role.team().name(), role.archetype().name(),
                role.scores().complexity(), role.scores().stability(), role.scores().mimicry());
            return new RoleGuideEntryView(roleView, category, role.id().equals(ownRoleId), possible.contains(role.id()));
        }).toList();
    }

    private java.util.Set<String> latestGrimoireRoleIds(GamePlayer viewer) {
        List<net.methanium.veiled.game.information.KnowledgeEntry> entries = viewer.knowledge().entries();
        for (int index = entries.size() - 1; index >= 0; index--) {
            var entry = entries.get(index);
            if (entry.value().type() != InformationValueType.GRIMOIRE) continue;
            return entry.value().grimoire().stream().map(value -> value.roleId())
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        }
        return java.util.Set.of();
=======
        java.util.Set<String> known = new java.util.HashSet<>();
        var entries = viewer.knowledge().entries();
        entries.stream().filter(entry -> entry.value().type() == InformationValueType.GRIMOIRE)
            .reduce((first, second) -> second)
            .ifPresent(entry -> entry.value().grimoire().forEach(value -> known.add(value.roleId())));
        entries.stream().filter(entry -> entry.type() == ObservationType.ROLE_PRESENT)
            .map(entry -> entry.value().roleId()).filter(java.util.Objects::nonNull).forEach(known::add);
        entries.stream().filter(entry -> entry.type() == ObservationType.PLAYER_ROLE)
            .map(entry -> entry.value().roleId()).filter(java.util.Objects::nonNull).forEach(known::add);
        entries.stream().filter(entry -> entry.type() != ObservationType.ROLE_ABSENT)
            .forEach(entry -> {
                var value = entry.value();
                if (value.type() == InformationValueType.ROLES) known.addAll(value.roleIds());
                else if (value.type() == InformationValueType.PLAYER_ROLE_PAIRS) {
                    value.playerRoles().forEach(pair -> known.add(pair.roleId()));
                } else if (value.type() == InformationValueType.CANDIDATE_ROLE
                        && !value.candidateRole().noneInPlay()) {
                    known.add(value.candidateRole().roleId());
                }
            });
        java.util.Set<String> possible = session.possibleRoleIds();
        return session.content().allRoles().stream().map(role -> {
            RoleGuideCategory category = known.contains(role.id()) ? RoleGuideCategory.KNOWN
                : possible.contains(role.id()) ? RoleGuideCategory.POSSIBLE : RoleGuideCategory.EXISTING;
            return new RoleGuideEntryView(roleView(role), category, role.id().equals(ownRoleId), possible.contains(role.id()));
        }).toList();
    }

    private RolePublicView roleView(RoleDefinition role) {
        return new RolePublicView(role.id(), role.nameTranslationKey(), role.descriptionTranslationKey(),
            role.team().name(), role.archetype().name(), role.scores().complexity(), role.scores().stability(),
            role.scores().mimicry());
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
    }

    private GameResultView result(GameSession session) {
        var outcome = session.outcome();
        if (outcome == null) return null;
        return new GameResultView(outcome.winningTeam().name(), outcome.ruleId(), outcome.reasonTranslationKey(),
            session.playersBySeat().stream().map(player -> new FinalPlayerView(
                player.id(), session.playerName(player.id()), player.role().startingDefinition().id(),
                player.role().definition().id(), player.alive())).toList());
    }

    private AbilityView ability(GameSession session, GamePlayer viewer, AbilityInstance ability) {
        TargetSpec targetSpec = ability.definition().effectiveTargetSpec(
            new TargetSpecContext(session, viewer, ability));
        AbilityTarget selected = session.actions().selectedTarget(viewer.id(), ability.instanceId());
        boolean manual = ability.definition().actionWindow() != ActionWindow.NONE;
        boolean available = manual && ability.hasUses()
            && lifeAllowed(viewer, ability.definition().ownerLifePolicy())
            && windowAllowed(session.phase(), ability.definition().actionWindow())
            && !session.actions().selectionLocked(viewer.id())
            && !session.statuses().hasFlag(viewer, StatusFlag.BLOCK_ACTIVE_ABILITIES)
            && ability.definition().availabilityRule().available(
                new AbilityAvailabilityContext(session, viewer, ability, null));
        var presentation = ActionPresentationRegistry.forAbility(ability.definition().id());
        return new AbilityView(
            ability.instanceId(), ability.definition().id(),
            ability.definition().nameTranslationKey(),
            ability.definition().descriptionTranslationKey(),
            presentation.id(), presentation.menu(), presentation.hotbar(),
            ability.usesRemaining(), targetSpec,
            selected == null ? null : AbilityTargetData.from(selected),
            ability.definition().choiceRequirement(),
            session.actions().nightDecisionState(viewer, ability),
            session.actions().selectionLocked(viewer.id()), manual, available
        );
    }

    private boolean windowAllowed(MatchPhase phase, ActionWindow window) {
        return switch (window) {
            case FREE_DAY -> phase == MatchPhase.FREE_DAY;
            case NIGHT -> phase == MatchPhase.NIGHT_SELECTION;
            case NONE -> false;
        };
    }

    private List<PendingPromptView> prompts(GameSession session, GamePlayer viewer) {
        return session.prompts().pending().stream()
            .filter(prompt -> prompt.player().equals(viewer.id())
                || prompt.visibility() == net.methanium.veiled.game.ability.PromptVisibility.PUBLIC)
            .map(prompt -> {
                AbilityInstance ability = session.findAbility(session.player(prompt.player()), prompt.abilityInstance());
                boolean ownPrompt = prompt.player().equals(viewer.id());
                boolean answerable = ownPrompt
                    && !session.prompts().hasAnswer(prompt.promptId())
                    && (prompt.choiceRequirement() == net.methanium.veiled.game.ability.ChoiceRequirement.REQUIRED
                        || prompt.deadlineTick() > session.currentTick());
                return new PendingPromptView(prompt.promptId(), prompt.player(),
                    ownPrompt ? ability.definition().id() : null,
                    ownPrompt ? ability.definition().nameTranslationKey() : null,
                    ownPrompt ? ability.definition().descriptionTranslationKey() : null,
                    ownPrompt ? ActionPresentationRegistry.forAbility(ability.definition().id()) : null,
                    prompt.targetSpec(), prompt.visibility(), prompt.choiceRequirement(), prompt.deadlineTick(),
                    answerable);
            }).toList();
    }

    private boolean lifeAllowed(GamePlayer player, OwnerLifePolicy policy) {
        return switch (policy) {
            case ALIVE_ONLY -> player.alive();
            case DEAD_ONLY -> !player.alive();
            case ALIVE_OR_DEAD -> true;
            case ON_DEATH_ONLY -> false;
        };
    }

    private ArchetypePresetView preset(ArchetypePreset preset, int playerCount) {
        var counts = preset.countsFor(playerCount);
        return new ArchetypePresetView(
            preset.id(), preset.minimumPlayers(), preset.maximumPlayers(),
            counts.villagers(), counts.burdeners(), counts.accomplices(), counts.instigators()
        );
    }

    private PositionView position(GameSession session, UUID playerId) {
        var assignment = session.positionFor(playerId);
        if (assignment == null) return null;
        var region = assignment.region();
        var transition = session.positionController().transition(playerId);
        return new PositionView(
            assignment.kind(), session.host().runtimeWorldId(), region.x(), region.y(), region.z(),
            region.radius(), transition == null ? 0 : transition.graceEndTick()
        );
    }
}
