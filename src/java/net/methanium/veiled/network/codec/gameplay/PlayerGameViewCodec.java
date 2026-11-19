package net.methanium.veiled.network.codec.gameplay;

import net.methanium.veiled.game.knowledge.information.delivery.*;

import net.methanium.veiled.game.session.state.*;

import static net.methanium.veiled.network.codec.common.BoundedCodecPrimitives.*;

import java.util.List;
import java.util.function.Function;

import net.methanium.veiled.network.codec.common.BoundedCodecPrimitives;
import net.methanium.veiled.network.codec.gameplay.InformationSubjectCodec;
import net.methanium.veiled.network.codec.gameplay.AbilityTargetCodec;
import net.methanium.veiled.network.codec.reference.RolePublicViewCodec;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.knowledge.presentation.PublicDeclaration;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.ability.target.TargetLifeView;
import net.methanium.veiled.game.mechanics.ability.target.TargetLifeRequirement;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.mechanics.meeting.HandState;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public final class PlayerGameViewCodec {
    private PlayerGameViewCodec() {}

    public static final StreamCodec<RegistryFriendlyByteBuf, PlayerGameView> CODEC =
        StreamCodec.of(PlayerGameViewCodec::write, PlayerGameViewCodec::read);
    public static final StreamCodec<RegistryFriendlyByteBuf, PublicMatchView> PUBLIC_CODEC =
        StreamCodec.of(PlayerGameViewCodec::writePublic, PlayerGameViewCodec::readPublic);
    public static final StreamCodec<RegistryFriendlyByteBuf, PrivatePlayerView> PRIVATE_CODEC =
        StreamCodec.of(PlayerGameViewCodec::writePrivate, PlayerGameViewCodec::readPrivate);

    private static <T> List<T> list(RegistryFriendlyByteBuf buffer, Function<RegistryFriendlyByteBuf, T> reader) {
        return readList(buffer, reader, "Invalid view list size: ");
    }

    private static void targetSpec(RegistryFriendlyByteBuf buffer, TargetSpec value) {
        buffer.writeEnum(value.kind());
        buffer.writeVarInt(value.minimumPlayers());
        buffer.writeVarInt(value.maximumPlayers());
        buffer.writeEnum(value.life());
        buffer.writeBoolean(value.allowSelf());
        buffer.writeEnum(value.lifeView());
        BoundedCodecPrimitives.list(buffer, value.exclusions(), (out, exclusion) -> {
            uuid(out, exclusion.player());
            string(out, exclusion.reasonTranslationKey());
        });
        optional(buffer, value.allowedRoleIds(), (out, roles) -> BoundedCodecPrimitives.list(out, roles.stream().sorted().toList(), BoundedCodecPrimitives::string));
    }

    private static TargetSpec targetSpec(RegistryFriendlyByteBuf buffer) {
        return new TargetSpec(buffer.readEnum(TargetInputKind.class), buffer.readVarInt(), buffer.readVarInt(),
            buffer.readEnum(TargetLifeRequirement.class), buffer.readBoolean(), buffer.readEnum(TargetLifeView.class),
            list(buffer, in -> new net.methanium.veiled.game.mechanics.ability.target.TargetExclusion(uuid(in), string(in))),
            optional(buffer, in -> java.util.Set.copyOf(list(in, BoundedCodecPrimitives::string))));
    }

    private static void ability(RegistryFriendlyByteBuf buffer, AbilityView value) {
        uuid(buffer, value.instanceId());
        string(buffer, value.id());
        string(buffer, value.name());
        string(buffer, value.description());
        string(buffer, value.presentationId());
        buffer.writeVarInt(value.usesRemaining());
        targetSpec(buffer, value.targetSpec());
        optional(buffer, value.selectedTarget(), (out, target) -> AbilityTargetCodec.CODEC.encode(out, target));
        buffer.writeEnum(value.choiceRequirement());
        buffer.writeEnum(value.nightDecisionState());
        buffer.writeBoolean(value.selectionLocked());
        buffer.writeBoolean(value.manual());
        buffer.writeBoolean(value.availableNow());
        buffer.writeVarInt(value.autoPassSecondsRemaining());
    }

    private static void lunaticDecision(RegistryFriendlyByteBuf buffer, LunaticDecisionView value) {
        uuid(buffer, value.observationId());
        uuid(buffer, value.sourcePlayer());
        buffer.writeVarInt(value.round());
        buffer.writeLong(value.revision());
        string(buffer, value.apparentAbilityId());
        string(buffer, value.actionNameKey());
        string(buffer, value.presentationId());
        buffer.writeEnum(value.state());
        buffer.writeBoolean(value.locked());
        optional(buffer, value.target(), AbilityTargetCodec.CODEC::encode);
        BoundedCodecPrimitives.list(buffer, value.killBadgeTargets(), BoundedCodecPrimitives::uuid);
    }

    private static LunaticDecisionView lunaticDecision(RegistryFriendlyByteBuf buffer) {
        return new LunaticDecisionView(uuid(buffer), uuid(buffer), buffer.readVarInt(), buffer.readLong(),
            string(buffer), string(buffer), string(buffer), buffer.readEnum(NightDecisionState.class),
            buffer.readBoolean(), optional(buffer, AbilityTargetCodec.CODEC::decode), list(buffer, BoundedCodecPrimitives::uuid));
    }

    private static void nightResponse(RegistryFriendlyByteBuf buffer, NightResponseView value) {
        buffer.writeBoolean(value.required());
        buffer.writeLong(value.requiredRevision());
        buffer.writeBoolean(value.confirmed());
    }

    private static NightResponseView nightResponse(RegistryFriendlyByteBuf buffer) {
        return new NightResponseView(buffer.readBoolean(), buffer.readLong(), buffer.readBoolean());
    }

    private static AbilityView ability(RegistryFriendlyByteBuf buffer) {
        return new AbilityView(uuid(buffer), string(buffer), string(buffer), string(buffer), string(buffer), buffer.readVarInt(),
            targetSpec(buffer), optional(buffer, AbilityTargetCodec.CODEC::decode),
            buffer.readEnum(ChoiceRequirement.class), buffer.readEnum(NightDecisionState.class),
            buffer.readBoolean(), buffer.readBoolean(), buffer.readBoolean(), buffer.readVarInt());
    }

    private static void prompt(RegistryFriendlyByteBuf buffer, PendingPromptView value) {
        uuid(buffer, value.promptId());
        uuid(buffer, value.ownerId());
        optional(buffer, value.abilityId(), BoundedCodecPrimitives::string);
        optional(buffer, value.abilityName(), BoundedCodecPrimitives::string);
        optional(buffer, value.abilityDescription(), BoundedCodecPrimitives::string);
        optional(buffer, value.presentationId(), BoundedCodecPrimitives::string);
        targetSpec(buffer, value.targetSpec());
        buffer.writeEnum(value.visibility());
        buffer.writeEnum(value.choiceRequirement());
        buffer.writeLong(value.timeoutTick());
        buffer.writeBoolean(value.canAnswer());
    }

    private static PendingPromptView prompt(RegistryFriendlyByteBuf buffer) {
        return new PendingPromptView(uuid(buffer), uuid(buffer), optional(buffer, BoundedCodecPrimitives::string),
            optional(buffer, BoundedCodecPrimitives::string), optional(buffer, BoundedCodecPrimitives::string),
            optional(buffer, BoundedCodecPrimitives::string), targetSpec(buffer),
            buffer.readEnum(PromptVisibility.class), buffer.readEnum(ChoiceRequirement.class),
            buffer.readLong(), buffer.readBoolean());
    }

    private static void knowledge(RegistryFriendlyByteBuf buffer, KnowledgeView value) {
        buffer.writeEnum(value.type());
        InformationSubjectCodec.CODEC.encode(buffer, value.subject());
        InformationValueCodec.CODEC.encode(buffer, value.value());
        string(buffer, value.source());
        buffer.writeVarInt(value.round());
        buffer.writeEnum(value.phase());
    }

    private static KnowledgeView knowledge(RegistryFriendlyByteBuf buffer) {
        return new KnowledgeView(buffer.readEnum(ObservationType.class), InformationSubjectCodec.CODEC.decode(buffer),
            InformationValueCodec.CODEC.decode(buffer), string(buffer), buffer.readVarInt(), buffer.readEnum(MatchPhase.class));
    }

    private static void badTeamMember(RegistryFriendlyByteBuf buffer, BadTeamMemberView value) {
        uuid(buffer, value.playerId());
        buffer.writeEnum(value.archetype());
    }

    private static BadTeamMemberView badTeamMember(RegistryFriendlyByteBuf buffer) {
        return new BadTeamMemberView(uuid(buffer), buffer.readEnum(RoleArchetype.class));
    }

    private static void player(RegistryFriendlyByteBuf buffer, PlayerPublicView value) {
        uuid(buffer, value.id());
        string(buffer, value.name());
        buffer.writeBoolean(value.alive());
        buffer.writeEnum(value.handState());
        buffer.writeVarInt(value.seatIndex());
    }

    private static PlayerPublicView player(RegistryFriendlyByteBuf buffer) {
        return new PlayerPublicView(uuid(buffer), string(buffer), buffer.readBoolean(),
            buffer.readEnum(HandState.class), buffer.readVarInt());
    }

    private static void publicAction(RegistryFriendlyByteBuf buffer, PublicActionView value) {
        buffer.writeVarInt(value.round());
        buffer.writeLong(value.tick());
        uuid(buffer, value.actorId());
        string(buffer, value.presentationId());
        buffer.writeEnum(value.kind());
        AbilityTargetCodec.CODEC.encode(buffer, value.target());
    }

    private static PublicActionView publicAction(RegistryFriendlyByteBuf buffer) {
        return new PublicActionView(buffer.readVarInt(), buffer.readLong(), uuid(buffer),
            string(buffer),
            buffer.readEnum(PublicActionKind.class), AbilityTargetCodec.CODEC.decode(buffer));
    }

    private static void roster(RegistryFriendlyByteBuf buffer, RosterConfigurationView value) {
        buffer.writeVarInt(value.villagers());
        buffer.writeVarInt(value.burdeners());
        buffer.writeVarInt(value.accomplices());
        buffer.writeVarInt(value.instigators());
        buffer.writeVarInt(value.neutrals());
    }

    private static RosterConfigurationView roster(RegistryFriendlyByteBuf buffer) {
        return new RosterConfigurationView(buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt());
    }

    private static void publicParameters(RegistryFriendlyByteBuf buffer, PublicMatchParametersView value) {
        PublicRoleRuleViewCodec.writeList(buffer, value.roleRules());
        buffer.writeVarInt(value.publicHitmanTargetRoleIds().size());
        value.publicHitmanTargetRoleIds().forEach(buffer::writeUtf);
    }

    private static PublicMatchParametersView publicParameters(RegistryFriendlyByteBuf buffer) {
        var rules = PublicRoleRuleViewCodec.readList(buffer);
        int count = buffer.readVarInt();
        if (count < 0 || count > 128) throw new IllegalArgumentException("Invalid Hitman target list size");
        java.util.List<String> targets = new java.util.ArrayList<>(count);
        for (int i = 0; i < count; i++) targets.add(buffer.readUtf(128));
        return new PublicMatchParametersView(rules, targets);
    }

    private static void position(RegistryFriendlyByteBuf buffer, PositionView value) {
        buffer.writeEnum(value.kind());
        string(buffer, value.levelId());
        buffer.writeDouble(value.x());
        buffer.writeDouble(value.y());
        buffer.writeDouble(value.z());
        buffer.writeDouble(value.radius());
        buffer.writeLong(value.arrivalTicksRemaining());
        buffer.writeBoolean(value.atRequiredPosition());
    }

    private static PositionView position(RegistryFriendlyByteBuf buffer) {
        return new PositionView(buffer.readEnum(PositionKind.class), string(buffer), buffer.readDouble(),
            buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readLong(), buffer.readBoolean());
    }

    private static void tableLayout(RegistryFriendlyByteBuf buffer, TableLayoutView value) {
        buffer.writeVarInt(value.seatCount());
        buffer.writeVarInt(value.executionSlotCount());
    }

    private static TableLayoutView tableLayout(RegistryFriendlyByteBuf buffer) {
        return new TableLayoutView(buffer.readVarInt(), buffer.readVarInt());
    }

    private static void nomination(RegistryFriendlyByteBuf buffer, NominationView value) {
        buffer.writeBoolean(value.available());
        buffer.writeVarInt(value.remainingNominations());
        targetSpec(buffer, value.targetSpec());
        BoundedCodecPrimitives.list(buffer, value.blockedTargets(), BoundedCodecPrimitives::uuid);
    }

    private static NominationView nomination(RegistryFriendlyByteBuf buffer) {
        return new NominationView(buffer.readBoolean(), buffer.readVarInt(), targetSpec(buffer),
            list(buffer, BoundedCodecPrimitives::uuid));
    }

    private static void earlyEndVote(RegistryFriendlyByteBuf buffer, EarlyEndVoteView value) {
        buffer.writeBoolean(value.active());
        buffer.writeBoolean(value.canCall());
        buffer.writeLong(value.ticksRemaining());
    }

    private static EarlyEndVoteView earlyEndVote(RegistryFriendlyByteBuf buffer) {
        return new EarlyEndVoteView(buffer.readBoolean(), buffer.readBoolean(), buffer.readLong());
    }

    private static void meeting(RegistryFriendlyByteBuf buffer, MeetingPublicView value) {
        buffer.writeEnum(value.state());
        optional(buffer, value.currentNominee(), BoundedCodecPrimitives::uuid);
        BoundedCodecPrimitives.list(buffer, value.boardOccupants(), BoundedCodecPrimitives::uuid);
        buffer.writeLong(value.meetingRemainingTicks());
        buffer.writeLong(value.nominationEndTick());
    }

    private static MeetingPublicView meeting(RegistryFriendlyByteBuf buffer) {
        return new MeetingPublicView(buffer.readEnum(MeetingState.class), optional(buffer, BoundedCodecPrimitives::uuid),
            list(buffer, BoundedCodecPrimitives::uuid), buffer.readLong(), buffer.readLong());
    }

    private static void vote(RegistryFriendlyByteBuf buffer, PrivateVoteView value) {
        buffer.writeBoolean(value.yourTurn());
        buffer.writeLong(value.ticksRemaining());
        optional(buffer, value.lockedIntent(), (buf, intent) -> buf.writeEnum(intent));
    }

    private static PrivateVoteView vote(RegistryFriendlyByteBuf buffer) {
        return new PrivateVoteView(buffer.readBoolean(), buffer.readLong(),
            optional(buffer, buf -> buf.readEnum(net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent.class)));
    }

    private static void finalPlayer(RegistryFriendlyByteBuf buffer, FinalPlayerView value) {
        uuid(buffer, value.id());
        string(buffer, value.name());
        string(buffer, value.startingRoleId());
        string(buffer, value.finalRoleId());
        buffer.writeBoolean(value.alive());
    }

    private static FinalPlayerView finalPlayer(RegistryFriendlyByteBuf buffer) {
        return new FinalPlayerView(uuid(buffer), string(buffer), string(buffer), string(buffer), buffer.readBoolean());
    }

    private static void publicDeclaration(RegistryFriendlyByteBuf buffer, PublicDeclaration value) {
        buffer.writeVarLong(value.sequence());
        buffer.writeVarInt(value.round());
        string(buffer, value.titleTranslationKey());
        string(buffer, value.subtitleTranslationKey());
        string(buffer, value.argument());
    }

    private static PublicDeclaration publicDeclaration(RegistryFriendlyByteBuf buffer) {
        return new PublicDeclaration(buffer.readVarLong(), buffer.readVarInt(), string(buffer), string(buffer), string(buffer));
    }

    private static void result(RegistryFriendlyByteBuf buffer, GameResultView value) {
        string(buffer, value.winningTeam());
        string(buffer, value.ruleId());
        string(buffer, value.descriptionTranslationKey());
        BoundedCodecPrimitives.list(buffer, value.players(), PlayerGameViewCodec::finalPlayer);
        BoundedCodecPrimitives.list(buffer, value.publicDeathAnnouncements(), (buf, announcement) -> {
            string(buf, announcement.titleTranslationKey());
            string(buf, announcement.argument());
        });
        BoundedCodecPrimitives.list(buffer, value.publicDeclarations(), PlayerGameViewCodec::publicDeclaration);
    }

    private static GameResultView result(RegistryFriendlyByteBuf buffer) {
        return new GameResultView(string(buffer), string(buffer), string(buffer),
            list(buffer, PlayerGameViewCodec::finalPlayer), list(buffer, buf ->
                new net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement(string(buf), string(buf))),
            list(buffer, PlayerGameViewCodec::publicDeclaration));
    }

    private static void clientTiming(RegistryFriendlyByteBuf buffer, ClientTimingView value) {
        buffer.writeLong(value.eventSplashTicks());
        buffer.writeLong(value.votingPopupTicks());
    }

    private static ClientTimingView clientTiming(RegistryFriendlyByteBuf buffer) {
        return new ClientTimingView(buffer.readLong(), buffer.readLong());
    }

    private static void writePrivateIdentity(RegistryFriendlyByteBuf buffer, RolePublicView role, List<String> winConditions,
            boolean alive, boolean nightReady, int deadYesVotesRemaining, List<AbilityView> abilities,
            List<PendingPromptView> prompts, List<KnowledgeView> knowledge, List<BadTeamMemberView> badTeamMembers) {
        RolePublicViewCodec.write(buffer, role);
        BoundedCodecPrimitives.list(buffer, winConditions, BoundedCodecPrimitives::string);
        buffer.writeBoolean(alive);
        buffer.writeBoolean(nightReady);
        buffer.writeVarInt(deadYesVotesRemaining);
        BoundedCodecPrimitives.list(buffer, abilities, PlayerGameViewCodec::ability);
        BoundedCodecPrimitives.list(buffer, prompts, PlayerGameViewCodec::prompt);
        BoundedCodecPrimitives.list(buffer, knowledge, PlayerGameViewCodec::knowledge);
        BoundedCodecPrimitives.list(buffer, badTeamMembers, PlayerGameViewCodec::badTeamMember);
    }

    private static void writePrivateHistory(RegistryFriendlyByteBuf buffer, List<java.util.UUID> plaguePlayers,
            List<java.util.UUID> hostessNeighbours, List<java.util.UUID> adderPoisonPlayers, List<java.util.UUID> adderKillPlayers,
            List<LunaticDecisionView> lunaticDecisions, List<java.util.UUID> lunaticPlayers, NightResponseView nightResponse) {
        BoundedCodecPrimitives.list(buffer, plaguePlayers, BoundedCodecPrimitives::uuid);
        BoundedCodecPrimitives.list(buffer, hostessNeighbours, BoundedCodecPrimitives::uuid);
        BoundedCodecPrimitives.list(buffer, adderPoisonPlayers, BoundedCodecPrimitives::uuid);
        BoundedCodecPrimitives.list(buffer, adderKillPlayers, BoundedCodecPrimitives::uuid);
        BoundedCodecPrimitives.list(buffer, lunaticDecisions, PlayerGameViewCodec::lunaticDecision);
        BoundedCodecPrimitives.list(buffer, lunaticPlayers, BoundedCodecPrimitives::uuid);
        nightResponse(buffer, nightResponse);
    }

    private static void write(RegistryFriendlyByteBuf buffer, PlayerGameView view) {
        uuid(buffer, view.matchId());
        uuid(buffer, view.selfId());
        buffer.writeEnum(view.phase());
        buffer.writeVarInt(view.round());
        buffer.writeLong(view.ticksRemaining());
        writePrivateIdentity(buffer, view.ownRole(), view.ownWinConditions(), view.alive(), view.nightReady(),
            view.deadYesVotesRemaining(), view.abilities(), view.prompts(), view.knowledge(), view.badTeamMembers());
        BoundedCodecPrimitives.list(buffer, view.players(), PlayerGameViewCodec::player);
        BoundedCodecPrimitives.list(buffer, view.publicActions(), PlayerGameViewCodec::publicAction);
        roster(buffer, view.publicRoster());
        publicParameters(buffer, view.publicParameters());
        optional(buffer, view.requiredPosition(), PlayerGameViewCodec::position);
        nomination(buffer, view.nomination());
        earlyEndVote(buffer, view.earlyEndVote());
        tableLayout(buffer, view.tableLayout());
        meeting(buffer, view.meeting());
        vote(buffer, view.vote());
        clientTiming(buffer, view.clientTiming());
        optional(buffer, view.result(), PlayerGameViewCodec::result);
        writeRoleProgress(buffer, view.roleState());
        BoundedCodecPrimitives.list(buffer, view.publicDeclarations(), PlayerGameViewCodec::publicDeclaration);
        writePrivateHistory(buffer, view.roleState().plaguePlayers(), view.roleState().hostessNeighbours(), view.roleState().adderPoisonPlayers(),
            view.roleState().adderKillPlayers(), view.roleState().observedLunaticDecisions(), view.roleState().knownLunaticPlayers(), view.nightResponse());
        buffer.writeBoolean(view.paused());
    }

    private static void writeRoleProgress(RegistryFriendlyByteBuf buffer, RolePrivateState state) {
        BoundedCodecPrimitives.list(buffer, state.hitmanTargets(), BoundedCodecPrimitives::string);
        BoundedCodecPrimitives.list(buffer, state.hitmanCompleted(), BoundedCodecPrimitives::string);
        buffer.writeVarInt(state.hunterTrophies());
    }

    private static PlayerGameView read(RegistryFriendlyByteBuf buffer) {
        var matchId = uuid(buffer);
        var selfId = uuid(buffer);
        var phase = buffer.readEnum(MatchPhase.class);
        var round = buffer.readVarInt();
        var ticksRemaining = buffer.readLong();
        var ownRole = RolePublicViewCodec.read(buffer);
        var ownWinConditions = list(buffer, BoundedCodecPrimitives::string);
        var alive = buffer.readBoolean();
        var nightReady = buffer.readBoolean();
        var deadYesVotesRemaining = buffer.readVarInt();
        var abilities = list(buffer, PlayerGameViewCodec::ability);
        var prompts = list(buffer, PlayerGameViewCodec::prompt);
        var knowledge = list(buffer, PlayerGameViewCodec::knowledge);
        var badTeamMembers = list(buffer, PlayerGameViewCodec::badTeamMember);
        var players = list(buffer, PlayerGameViewCodec::player);
        var publicActions = list(buffer, PlayerGameViewCodec::publicAction);
        var publicRoster = roster(buffer);
        var publicParameters = publicParameters(buffer);
        var requiredPosition = optional(buffer, PlayerGameViewCodec::position);
        var nomination = nomination(buffer);
        var earlyEndVote = earlyEndVote(buffer);
        var tableLayout = tableLayout(buffer);
        var meeting = meeting(buffer);
        var vote = vote(buffer);
        var clientTiming = clientTiming(buffer);
        var result = optional(buffer, PlayerGameViewCodec::result);
        var hitmanTargets = list(buffer, BoundedCodecPrimitives::string);
        var hitmanCompleted = list(buffer, BoundedCodecPrimitives::string);
        int hunterTrophies = buffer.readVarInt();
        var publicDeclarations = list(buffer, PlayerGameViewCodec::publicDeclaration);
        var roleState = new net.methanium.veiled.network.view.gameplay.participant.RolePrivateState(
            hitmanTargets, hitmanCompleted, hunterTrophies,
            list(buffer, BoundedCodecPrimitives::uuid), list(buffer, BoundedCodecPrimitives::uuid),
            list(buffer, BoundedCodecPrimitives::uuid), list(buffer, BoundedCodecPrimitives::uuid),
            list(buffer, PlayerGameViewCodec::lunaticDecision), list(buffer, BoundedCodecPrimitives::uuid));
        var nightResponse = nightResponse(buffer);
        var paused = buffer.readBoolean();
        return new PlayerGameView(
            matchId, selfId, phase, round, ticksRemaining, ownRole,
            ownWinConditions, alive, nightReady, deadYesVotesRemaining, abilities, prompts,
            knowledge, badTeamMembers, players, publicActions, publicRoster, publicParameters,
            requiredPosition, nomination, earlyEndVote, tableLayout, meeting, vote,
            clientTiming, result, roleState, publicDeclarations, nightResponse, paused);
    }

    private static void writePublic(RegistryFriendlyByteBuf buffer, PublicMatchView view) {
        uuid(buffer, view.matchId());
        buffer.writeLong(view.revision());
        buffer.writeLong(view.sampledTick());
        buffer.writeEnum(view.phase());
        buffer.writeVarInt(view.round());
        buffer.writeLong(view.ticksRemaining());
        BoundedCodecPrimitives.list(buffer, view.players(), PlayerGameViewCodec::player);
        BoundedCodecPrimitives.list(buffer, view.publicActions(), PlayerGameViewCodec::publicAction);
        roster(buffer, view.publicRoster());
        publicParameters(buffer, view.publicParameters());
        tableLayout(buffer, view.tableLayout());
        meeting(buffer, view.meeting());
        clientTiming(buffer, view.clientTiming());
        optional(buffer, view.result(), PlayerGameViewCodec::result);
        BoundedCodecPrimitives.list(buffer, view.publicDeclarations(), PlayerGameViewCodec::publicDeclaration);
        buffer.writeBoolean(view.paused());
    }

    private static PublicMatchView readPublic(RegistryFriendlyByteBuf buffer) {
        return new PublicMatchView(uuid(buffer), buffer.readLong(), buffer.readLong(), buffer.readEnum(MatchPhase.class),
            buffer.readVarInt(), buffer.readLong(), list(buffer, PlayerGameViewCodec::player),
            list(buffer, PlayerGameViewCodec::publicAction), roster(buffer), publicParameters(buffer), tableLayout(buffer),
            meeting(buffer), clientTiming(buffer), optional(buffer, PlayerGameViewCodec::result),
            list(buffer, PlayerGameViewCodec::publicDeclaration), buffer.readBoolean());
    }

    private static void writePrivate(RegistryFriendlyByteBuf buffer, PrivatePlayerView view) {
        uuid(buffer, view.matchId());
        buffer.writeLong(view.revision());
        buffer.writeLong(view.publicRevision());
        buffer.writeLong(view.sampledTick());
        uuid(buffer, view.viewerId());
        writePrivateIdentity(buffer, view.ownRole(), view.ownWinConditions(), view.alive(), view.nightReady(),
            view.deadYesVotesRemaining(), view.abilities(), view.prompts(), view.knowledge(), view.badTeamMembers());
        optional(buffer, view.requiredPosition(), PlayerGameViewCodec::position);
        nomination(buffer, view.nomination());
        earlyEndVote(buffer, view.earlyEndVote());
        vote(buffer, view.vote());
        writeRoleProgress(buffer, view.roleState());
        writePrivateHistory(buffer, view.roleState().plaguePlayers(), view.roleState().hostessNeighbours(), view.roleState().adderPoisonPlayers(),
            view.roleState().adderKillPlayers(), view.roleState().observedLunaticDecisions(), view.roleState().knownLunaticPlayers(), view.nightResponse());
    }

    private static PrivatePlayerView readPrivate(RegistryFriendlyByteBuf buffer) {
        return new PrivatePlayerView(
            uuid(buffer),
            buffer.readLong(),
            buffer.readLong(),
            buffer.readLong(),
            uuid(buffer),
            RolePublicViewCodec.read(buffer),
            list(buffer, BoundedCodecPrimitives::string),
            buffer.readBoolean(),
            buffer.readBoolean(),
            buffer.readVarInt(),
            list(buffer, PlayerGameViewCodec::ability),
            list(buffer, PlayerGameViewCodec::prompt),
            list(buffer, PlayerGameViewCodec::knowledge),
            list(buffer, PlayerGameViewCodec::badTeamMember),
            optional(buffer, PlayerGameViewCodec::position),
            nomination(buffer),
            earlyEndVote(buffer),
            vote(buffer),
            new net.methanium.veiled.network.view.gameplay.participant.RolePrivateState(list(buffer, BoundedCodecPrimitives::string), list(buffer, BoundedCodecPrimitives::string), buffer.readVarInt(), list(buffer, BoundedCodecPrimitives::uuid), list(buffer, BoundedCodecPrimitives::uuid), list(buffer, BoundedCodecPrimitives::uuid), list(buffer, BoundedCodecPrimitives::uuid), list(buffer, PlayerGameViewCodec::lunaticDecision), list(buffer, BoundedCodecPrimitives::uuid)),
            nightResponse(buffer));
    }
}
