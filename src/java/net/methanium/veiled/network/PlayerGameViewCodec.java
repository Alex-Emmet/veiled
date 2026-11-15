package net.methanium.veiled.network;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;

import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.presentation.PublicDeclaration;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.ability.PromptVisibility;
import net.methanium.veiled.game.ability.TargetInputKind;
import net.methanium.veiled.game.ability.TargetLifeView;
import net.methanium.veiled.game.ability.TargetLifeRequirement;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.meeting.HandState;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.game.action.NightDecisionState;
import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.network.view.*;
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

    private static <T> void list(RegistryFriendlyByteBuf buffer, List<T> values,
            BiConsumer<RegistryFriendlyByteBuf, T> write) {
        buffer.writeVarInt(values.size());
        values.forEach(value -> write.accept(buffer, value));
    }

    private static <T> List<T> list(RegistryFriendlyByteBuf buffer, Function<RegistryFriendlyByteBuf, T> read) {
        int count = buffer.readVarInt();
        if (count < 0 || count > 4096) throw new IllegalArgumentException("Invalid view list size: " + count);
        List<T> values = new ArrayList<>(count);
        for (int index = 0; index < count; index++) values.add(read.apply(buffer));
        return List.copyOf(values);
    }

    private static <T> void optional(RegistryFriendlyByteBuf buffer, T value,
            BiConsumer<RegistryFriendlyByteBuf, T> write) {
        buffer.writeBoolean(value != null);
        if (value != null) write.accept(buffer, value);
    }

    private static <T> T optional(RegistryFriendlyByteBuf buffer, Function<RegistryFriendlyByteBuf, T> read) {
        return buffer.readBoolean() ? read.apply(buffer) : null;
    }

    private static void string(RegistryFriendlyByteBuf buffer, String value) { buffer.writeUtf(value); }
    private static String string(RegistryFriendlyByteBuf buffer) { return buffer.readUtf(); }
    private static void uuid(RegistryFriendlyByteBuf buffer, UUID value) { buffer.writeUUID(value); }
    private static UUID uuid(RegistryFriendlyByteBuf buffer) { return buffer.readUUID(); }

    private static void targetSpec(RegistryFriendlyByteBuf buffer, TargetSpec value) {
        buffer.writeEnum(value.kind());
        buffer.writeVarInt(value.minimumPlayers());
        buffer.writeVarInt(value.maximumPlayers());
        buffer.writeEnum(value.life());
        buffer.writeBoolean(value.allowSelf());
        buffer.writeEnum(value.lifeView());
        list(buffer, value.exclusions(), (out, exclusion) -> {
            uuid(out, exclusion.player());
            string(out, exclusion.reasonTranslationKey());
        });
        optional(buffer, value.allowedRoleIds(), (out, roles) -> list(out, roles.stream().sorted().toList(), PlayerGameViewCodec::string));
    }

    private static TargetSpec targetSpec(RegistryFriendlyByteBuf buffer) {
        return new TargetSpec(buffer.readEnum(TargetInputKind.class), buffer.readVarInt(), buffer.readVarInt(),
            buffer.readEnum(TargetLifeRequirement.class), buffer.readBoolean(), buffer.readEnum(TargetLifeView.class),
            list(buffer, in -> new net.methanium.veiled.game.ability.TargetExclusion(uuid(in), string(in))),
            optional(buffer, in -> java.util.Set.copyOf(list(in, PlayerGameViewCodec::string))));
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
        list(buffer, value.killBadgeTargets(), PlayerGameViewCodec::uuid);
    }

    private static LunaticDecisionView lunaticDecision(RegistryFriendlyByteBuf buffer) {
        return new LunaticDecisionView(uuid(buffer), uuid(buffer), buffer.readVarInt(), buffer.readLong(),
            string(buffer), string(buffer), string(buffer), buffer.readEnum(NightDecisionState.class),
            buffer.readBoolean(), optional(buffer, AbilityTargetCodec.CODEC::decode), list(buffer, PlayerGameViewCodec::uuid));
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
        optional(buffer, value.abilityId(), PlayerGameViewCodec::string);
        optional(buffer, value.abilityName(), PlayerGameViewCodec::string);
        optional(buffer, value.abilityDescription(), PlayerGameViewCodec::string);
        optional(buffer, value.presentationId(), PlayerGameViewCodec::string);
        targetSpec(buffer, value.targetSpec());
        buffer.writeEnum(value.visibility());
        buffer.writeEnum(value.choiceRequirement());
        buffer.writeLong(value.timeoutTick());
        buffer.writeBoolean(value.canAnswer());
    }

    private static PendingPromptView prompt(RegistryFriendlyByteBuf buffer) {
        return new PendingPromptView(uuid(buffer), uuid(buffer), optional(buffer, PlayerGameViewCodec::string),
            optional(buffer, PlayerGameViewCodec::string), optional(buffer, PlayerGameViewCodec::string),
            optional(buffer, PlayerGameViewCodec::string), targetSpec(buffer),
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
        list(buffer, value.blockedTargets(), PlayerGameViewCodec::uuid);
    }

    private static NominationView nomination(RegistryFriendlyByteBuf buffer) {
        return new NominationView(buffer.readBoolean(), buffer.readVarInt(), targetSpec(buffer),
            list(buffer, PlayerGameViewCodec::uuid));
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
        optional(buffer, value.currentNominee(), PlayerGameViewCodec::uuid);
        list(buffer, value.boardOccupants(), PlayerGameViewCodec::uuid);
        buffer.writeLong(value.meetingRemainingTicks());
        buffer.writeLong(value.nominationEndTick());
    }

    private static MeetingPublicView meeting(RegistryFriendlyByteBuf buffer) {
        return new MeetingPublicView(buffer.readEnum(MeetingState.class), optional(buffer, PlayerGameViewCodec::uuid),
            list(buffer, PlayerGameViewCodec::uuid), buffer.readLong(), buffer.readLong());
    }

    private static void vote(RegistryFriendlyByteBuf buffer, PrivateVoteView value) {
        buffer.writeBoolean(value.yourTurn());
        buffer.writeLong(value.ticksRemaining());
        optional(buffer, value.lockedIntent(), (buf, intent) -> buf.writeEnum(intent));
    }

    private static PrivateVoteView vote(RegistryFriendlyByteBuf buffer) {
        return new PrivateVoteView(buffer.readBoolean(), buffer.readLong(),
            optional(buffer, buf -> buf.readEnum(net.methanium.veiled.game.meeting.VoteIntent.class)));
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
        list(buffer, value.players(), PlayerGameViewCodec::finalPlayer);
        list(buffer, value.publicDeathAnnouncements(), (buf, announcement) -> {
            string(buf, announcement.titleTranslationKey());
            string(buf, announcement.argument());
        });
        list(buffer, value.publicDeclarations(), PlayerGameViewCodec::publicDeclaration);
    }

    private static GameResultView result(RegistryFriendlyByteBuf buffer) {
        return new GameResultView(string(buffer), string(buffer), string(buffer),
            list(buffer, PlayerGameViewCodec::finalPlayer), list(buffer, buf ->
                new net.methanium.veiled.game.presentation.PublicDeathAnnouncement(string(buf), string(buf))),
            list(buffer, PlayerGameViewCodec::publicDeclaration));
    }

    private static void clientTiming(RegistryFriendlyByteBuf buffer, ClientTimingView value) {
        buffer.writeLong(value.eventSplashTicks());
        buffer.writeLong(value.votingPopupTicks());
    }

    private static ClientTimingView clientTiming(RegistryFriendlyByteBuf buffer) {
        return new ClientTimingView(buffer.readLong(), buffer.readLong());
    }

    private static void write(RegistryFriendlyByteBuf buffer, PlayerGameView view) {
        uuid(buffer, view.matchId());
        uuid(buffer, view.selfId());
        buffer.writeEnum(view.phase());
        buffer.writeVarInt(view.round());
        buffer.writeLong(view.ticksRemaining());
        RolePublicViewCodec.write(buffer, view.ownRole());
        list(buffer, view.ownWinConditions(), PlayerGameViewCodec::string);
        buffer.writeBoolean(view.alive());
        buffer.writeBoolean(view.nightReady());
        buffer.writeVarInt(view.deadYesVotesRemaining());
        list(buffer, view.abilities(), PlayerGameViewCodec::ability);
        list(buffer, view.prompts(), PlayerGameViewCodec::prompt);
        list(buffer, view.knowledge(), PlayerGameViewCodec::knowledge);
        list(buffer, view.badTeamMembers(), PlayerGameViewCodec::badTeamMember);
        list(buffer, view.players(), PlayerGameViewCodec::player);
        list(buffer, view.publicActions(), PlayerGameViewCodec::publicAction);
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
        list(buffer, view.privateHitmanTargetRoleIds(), PlayerGameViewCodec::string);
        list(buffer, view.privateHitmanCompletedRoleIds(), PlayerGameViewCodec::string);
        buffer.writeVarInt(view.privateHunterTrophies());
        list(buffer, view.publicDeclarations(), PlayerGameViewCodec::publicDeclaration);
        list(buffer, view.privatePlaguePlayers(), PlayerGameViewCodec::uuid);
        list(buffer, view.privateHostessNeighbours(), PlayerGameViewCodec::uuid);
        list(buffer, view.privateAdderPoisonPlayers(), PlayerGameViewCodec::uuid);
        list(buffer, view.privateAdderKillPlayers(), PlayerGameViewCodec::uuid);
        list(buffer, view.observedLunaticDecisions(), PlayerGameViewCodec::lunaticDecision);
        list(buffer, view.knownLunaticPlayers(), PlayerGameViewCodec::uuid);
        nightResponse(buffer, view.nightResponse());
        buffer.writeBoolean(view.paused());
    }

    private static PlayerGameView read(RegistryFriendlyByteBuf buffer) {
        return new PlayerGameView(uuid(buffer), uuid(buffer), buffer.readEnum(MatchPhase.class), buffer.readVarInt(), buffer.readLong(),
            RolePublicViewCodec.read(buffer), list(buffer, PlayerGameViewCodec::string),
            buffer.readBoolean(), buffer.readBoolean(), buffer.readVarInt(),
            list(buffer, PlayerGameViewCodec::ability), list(buffer, PlayerGameViewCodec::prompt),
            list(buffer, PlayerGameViewCodec::knowledge), list(buffer, PlayerGameViewCodec::badTeamMember),
            list(buffer, PlayerGameViewCodec::player),
            list(buffer, PlayerGameViewCodec::publicAction), roster(buffer), publicParameters(buffer),
            optional(buffer, PlayerGameViewCodec::position),
            nomination(buffer), earlyEndVote(buffer), tableLayout(buffer), meeting(buffer), vote(buffer), clientTiming(buffer),
            optional(buffer, PlayerGameViewCodec::result), list(buffer, PlayerGameViewCodec::string),
            list(buffer, PlayerGameViewCodec::string), buffer.readVarInt(), list(buffer, PlayerGameViewCodec::publicDeclaration),
            list(buffer, PlayerGameViewCodec::uuid), list(buffer, PlayerGameViewCodec::uuid),
            list(buffer, PlayerGameViewCodec::uuid), list(buffer, PlayerGameViewCodec::uuid),
            list(buffer, PlayerGameViewCodec::lunaticDecision), list(buffer, PlayerGameViewCodec::uuid), nightResponse(buffer), buffer.readBoolean());
    }

    private static void writePublic(RegistryFriendlyByteBuf buffer, PublicMatchView view) {
        uuid(buffer, view.matchId());
        buffer.writeLong(view.revision());
        buffer.writeLong(view.sampledTick());
        buffer.writeEnum(view.phase());
        buffer.writeVarInt(view.round());
        buffer.writeLong(view.ticksRemaining());
        list(buffer, view.players(), PlayerGameViewCodec::player);
        list(buffer, view.publicActions(), PlayerGameViewCodec::publicAction);
        roster(buffer, view.publicRoster());
        publicParameters(buffer, view.publicParameters());
        tableLayout(buffer, view.tableLayout());
        meeting(buffer, view.meeting());
        clientTiming(buffer, view.clientTiming());
        optional(buffer, view.result(), PlayerGameViewCodec::result);
        list(buffer, view.publicDeclarations(), PlayerGameViewCodec::publicDeclaration);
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
        RolePublicViewCodec.write(buffer, view.ownRole());
        list(buffer, view.ownWinConditions(), PlayerGameViewCodec::string);
        buffer.writeBoolean(view.alive());
        buffer.writeBoolean(view.nightReady());
        buffer.writeVarInt(view.deadYesVotesRemaining());
        list(buffer, view.abilities(), PlayerGameViewCodec::ability);
        list(buffer, view.prompts(), PlayerGameViewCodec::prompt);
        list(buffer, view.knowledge(), PlayerGameViewCodec::knowledge);
        list(buffer, view.badTeamMembers(), PlayerGameViewCodec::badTeamMember);
        optional(buffer, view.requiredPosition(), PlayerGameViewCodec::position);
        nomination(buffer, view.nomination());
        earlyEndVote(buffer, view.earlyEndVote());
        vote(buffer, view.vote());
        list(buffer, view.privateHitmanTargetRoleIds(), PlayerGameViewCodec::string);
        list(buffer, view.privateHitmanCompletedRoleIds(), PlayerGameViewCodec::string);
        buffer.writeVarInt(view.privateHunterTrophies());
        list(buffer, view.privatePlaguePlayers(), PlayerGameViewCodec::uuid);
        list(buffer, view.privateHostessNeighbours(), PlayerGameViewCodec::uuid);
        list(buffer, view.privateAdderPoisonPlayers(), PlayerGameViewCodec::uuid);
        list(buffer, view.privateAdderKillPlayers(), PlayerGameViewCodec::uuid);
        list(buffer, view.observedLunaticDecisions(), PlayerGameViewCodec::lunaticDecision);
        list(buffer, view.knownLunaticPlayers(), PlayerGameViewCodec::uuid);
        nightResponse(buffer, view.nightResponse());
    }

    private static PrivatePlayerView readPrivate(RegistryFriendlyByteBuf buffer) {
        return new PrivatePlayerView(uuid(buffer), buffer.readLong(), buffer.readLong(), buffer.readLong(), uuid(buffer),
            RolePublicViewCodec.read(buffer), list(buffer, PlayerGameViewCodec::string),
            buffer.readBoolean(), buffer.readBoolean(), buffer.readVarInt(), list(buffer, PlayerGameViewCodec::ability),
            list(buffer, PlayerGameViewCodec::prompt), list(buffer, PlayerGameViewCodec::knowledge),
            list(buffer, PlayerGameViewCodec::badTeamMember), optional(buffer, PlayerGameViewCodec::position),
            nomination(buffer), earlyEndVote(buffer), vote(buffer), list(buffer, PlayerGameViewCodec::string),
            list(buffer, PlayerGameViewCodec::string), buffer.readVarInt(),
            list(buffer, PlayerGameViewCodec::uuid), list(buffer, PlayerGameViewCodec::uuid),
            list(buffer, PlayerGameViewCodec::uuid), list(buffer, PlayerGameViewCodec::uuid),
            list(buffer, PlayerGameViewCodec::lunaticDecision), list(buffer, PlayerGameViewCodec::uuid), nightResponse(buffer));
    }
}
