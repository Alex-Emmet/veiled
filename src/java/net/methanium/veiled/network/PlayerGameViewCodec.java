package net.methanium.veiled.network;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;

import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.ability.PromptVisibility;
import net.methanium.veiled.game.ability.TargetInputKind;
import net.methanium.veiled.game.ability.TargetLifeView;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.information.GrimoireEntry;
import net.methanium.veiled.game.information.GrimoireMark;
import net.methanium.veiled.game.information.GrimoireMarkType;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.InformationValueType;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.information.PlayerRoleValue;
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
        buffer.writeBoolean(value.livingOnly());
        buffer.writeBoolean(value.allowSelf());
        buffer.writeEnum(value.lifeView());
    }

    private static TargetSpec targetSpec(RegistryFriendlyByteBuf buffer) {
        return new TargetSpec(buffer.readEnum(TargetInputKind.class), buffer.readVarInt(), buffer.readVarInt(),
            buffer.readBoolean(), buffer.readBoolean(), buffer.readEnum(TargetLifeView.class));
    }

    private static void ability(RegistryFriendlyByteBuf buffer, AbilityView value) {
        uuid(buffer, value.instanceId());
        string(buffer, value.id());
        string(buffer, value.name());
        string(buffer, value.description());
        string(buffer, value.presentationId());
        buffer.writeBoolean(value.menuBinding());
        buffer.writeBoolean(value.hotbarBinding());
        buffer.writeVarInt(value.usesRemaining());
        targetSpec(buffer, value.targetSpec());
        optional(buffer, value.selectedTarget(), (out, target) -> AbilityTargetCodec.CODEC.encode(out, target));
        buffer.writeEnum(value.choiceRequirement());
        buffer.writeEnum(value.nightDecisionState());
        buffer.writeBoolean(value.selectionLocked());
        buffer.writeBoolean(value.manual());
        buffer.writeBoolean(value.availableNow());
    }

    private static AbilityView ability(RegistryFriendlyByteBuf buffer) {
<<<<<<< HEAD
        return new AbilityView(uuid(buffer), string(buffer), string(buffer), string(buffer), string(buffer),
            buffer.readBoolean(), buffer.readBoolean(), buffer.readVarInt(),
            targetSpec(buffer), optional(buffer, AbilityTargetCodec.CODEC::decode), buffer.readBoolean(),
            buffer.readBoolean(), buffer.readBoolean());
=======
        return new AbilityView(uuid(buffer), string(buffer), string(buffer), string(buffer), string(buffer), buffer.readVarInt(),
            targetSpec(buffer), optional(buffer, AbilityTargetCodec.CODEC::decode),
            buffer.readEnum(ChoiceRequirement.class), buffer.readEnum(NightDecisionState.class),
            buffer.readBoolean(), buffer.readBoolean(), buffer.readBoolean());
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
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
        buffer.writeLong(value.deadlineTick());
        buffer.writeBoolean(value.canAnswer());
    }

    private static PendingPromptView prompt(RegistryFriendlyByteBuf buffer) {
        return new PendingPromptView(uuid(buffer), uuid(buffer), optional(buffer, PlayerGameViewCodec::string),
            optional(buffer, PlayerGameViewCodec::string), optional(buffer, PlayerGameViewCodec::string),
            optional(buffer, PlayerGameViewCodec::string), targetSpec(buffer),
            buffer.readEnum(PromptVisibility.class), buffer.readEnum(ChoiceRequirement.class),
            buffer.readLong(), buffer.readBoolean());
    }

    private static void information(RegistryFriendlyByteBuf buffer, InformationValue value) {
        buffer.writeEnum(value.type());
        switch (value.type()) {
            case BOOLEAN -> buffer.writeBoolean(value.booleanValue());
            case INTEGER -> buffer.writeVarInt(value.integerValue());
            case TEXT -> string(buffer, value.textValue());
            case ROLE, TEAM, ARCHETYPE -> string(buffer, value.roleId());
            case PLAYER -> uuid(buffer, value.player());
            case PLAYERS -> list(buffer, value.players(), PlayerGameViewCodec::uuid);
            case ROLES -> list(buffer, value.roleIds(), PlayerGameViewCodec::string);
            case PLAYER_ROLE_PAIRS -> list(buffer, value.playerRoles(), (out, pair) -> {
                uuid(out, pair.player());
                string(out, pair.roleId());
            });
            case CANDIDATE_ROLE -> {
                buffer.writeBoolean(value.candidateRole().noneInPlay());
                if (!value.candidateRole().noneInPlay()) {
                    list(buffer, value.candidateRole().players(), PlayerGameViewCodec::uuid);
                    string(buffer, value.candidateRole().roleId());
                }
            }
            case GRIMOIRE -> list(buffer, value.grimoire(), (out, entry) -> {
                uuid(out, entry.player());
                string(out, entry.roleId());
                string(out, entry.team());
                string(out, entry.archetype());
                out.writeBoolean(entry.alive());
                list(out, entry.marks(), (markBuffer, mark) -> {
                    markBuffer.writeEnum(mark.type());
                    optional(markBuffer, mark.detailId(), PlayerGameViewCodec::string);
                });
            });
        }
    }

    private static InformationValue information(RegistryFriendlyByteBuf buffer) {
        return switch (buffer.readEnum(InformationValueType.class)) {
            case BOOLEAN -> InformationValue.yesNo(buffer.readBoolean());
            case INTEGER -> InformationValue.integer(buffer.readVarInt());
            case TEXT -> InformationValue.text(string(buffer));
            case ROLE -> InformationValue.role(string(buffer));
            case TEAM -> InformationValue.team(string(buffer));
            case ARCHETYPE -> InformationValue.archetype(string(buffer));
            case PLAYER -> InformationValue.player(uuid(buffer));
            case PLAYERS -> InformationValue.players(list(buffer, PlayerGameViewCodec::uuid));
            case ROLES -> InformationValue.roles(list(buffer, PlayerGameViewCodec::string));
            case PLAYER_ROLE_PAIRS -> InformationValue.playerRoles(list(buffer,
                input -> new PlayerRoleValue(uuid(input), string(input))));
            case CANDIDATE_ROLE -> buffer.readBoolean() ? InformationValue.candidateNone()
                : InformationValue.candidateRole(list(buffer, PlayerGameViewCodec::uuid), string(buffer));
            case GRIMOIRE -> InformationValue.grimoire(list(buffer, input -> new GrimoireEntry(
                uuid(input), string(input), string(input), string(input), input.readBoolean(),
                list(input, markBuffer -> new GrimoireMark(markBuffer.readEnum(GrimoireMarkType.class),
                    optional(markBuffer, PlayerGameViewCodec::string))))));
        };
    }

    private static void knowledge(RegistryFriendlyByteBuf buffer, KnowledgeView value) {
        buffer.writeEnum(value.type());
        optional(buffer, value.targetPlayer(), PlayerGameViewCodec::uuid);
        information(buffer, value.value());
        string(buffer, value.source());
        buffer.writeVarInt(value.round());
        buffer.writeEnum(value.phase());
    }

    private static KnowledgeView knowledge(RegistryFriendlyByteBuf buffer) {
        return new KnowledgeView(buffer.readEnum(ObservationType.class), optional(buffer, PlayerGameViewCodec::uuid),
            information(buffer), string(buffer), buffer.readVarInt(), buffer.readEnum(MatchPhase.class));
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
        buffer.writeEnum(value.kind());
        AbilityTargetCodec.CODEC.encode(buffer, value.target());
    }

    private static PublicActionView publicAction(RegistryFriendlyByteBuf buffer) {
        return new PublicActionView(buffer.readVarInt(), buffer.readLong(), uuid(buffer),
            buffer.readEnum(PublicActionKind.class), AbilityTargetCodec.CODEC.decode(buffer));
    }

    private static void preset(RegistryFriendlyByteBuf buffer, ArchetypePresetView value) {
        string(buffer, value.id());
        buffer.writeVarInt(value.minimumPlayers());
        buffer.writeVarInt(value.maximumPlayers());
        buffer.writeVarInt(value.villagers());
        buffer.writeVarInt(value.burdeners());
        buffer.writeVarInt(value.accomplices());
        buffer.writeVarInt(value.instigators());
    }

    private static ArchetypePresetView preset(RegistryFriendlyByteBuf buffer) {
        return new ArchetypePresetView(string(buffer), buffer.readVarInt(), buffer.readVarInt(),
            buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt());
    }

    private static void role(RegistryFriendlyByteBuf buffer, RolePublicView value) {
        string(buffer, value.id());
        string(buffer, value.name());
        string(buffer, value.description());
        string(buffer, value.team());
        string(buffer, value.archetype());
        buffer.writeVarInt(value.complexity());
        buffer.writeVarInt(value.stability());
        buffer.writeVarInt(value.mimicry());
    }

    private static RolePublicView role(RegistryFriendlyByteBuf buffer) {
        return new RolePublicView(string(buffer), string(buffer), string(buffer), string(buffer), string(buffer),
            buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt());
    }

<<<<<<< HEAD
    private static void roleGuide(RegistryFriendlyByteBuf buffer, net.methanium.veiled.network.view.RoleGuideEntryView value) {
=======
    private static void roleGuide(RegistryFriendlyByteBuf buffer, RoleGuideEntryView value) {
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
        role(buffer, value.role());
        buffer.writeEnum(value.category());
        buffer.writeBoolean(value.ownRole());
        buffer.writeBoolean(value.guessable());
    }

<<<<<<< HEAD
    private static net.methanium.veiled.network.view.RoleGuideEntryView roleGuide(RegistryFriendlyByteBuf buffer) {
        return new net.methanium.veiled.network.view.RoleGuideEntryView(
            role(buffer), buffer.readEnum(net.methanium.veiled.network.view.RoleGuideCategory.class),
            buffer.readBoolean(), buffer.readBoolean());
=======
    private static RoleGuideEntryView roleGuide(RegistryFriendlyByteBuf buffer) {
        return new RoleGuideEntryView(role(buffer), buffer.readEnum(RoleGuideCategory.class), buffer.readBoolean(),
            buffer.readBoolean());
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
    }

    private static void position(RegistryFriendlyByteBuf buffer, PositionView value) {
        buffer.writeEnum(value.kind());
        string(buffer, value.levelId());
        buffer.writeDouble(value.x());
        buffer.writeDouble(value.y());
        buffer.writeDouble(value.z());
        buffer.writeDouble(value.radius());
        buffer.writeLong(value.graceDeadline());
    }

    private static PositionView position(RegistryFriendlyByteBuf buffer) {
        return new PositionView(buffer.readEnum(PositionKind.class), string(buffer), buffer.readDouble(),
            buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readLong());
    }

    private static void tableLayout(RegistryFriendlyByteBuf buffer, TableLayoutView value) {
        buffer.writeVarInt(value.seatCount());
        buffer.writeVarInt(value.executionSlotCount());
    }

    private static TableLayoutView tableLayout(RegistryFriendlyByteBuf buffer) {
        return new TableLayoutView(buffer.readVarInt(), buffer.readVarInt());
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
    }

    private static PrivateVoteView vote(RegistryFriendlyByteBuf buffer) {
        return new PrivateVoteView(buffer.readBoolean(), buffer.readLong());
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

    private static void result(RegistryFriendlyByteBuf buffer, GameResultView value) {
        string(buffer, value.winningTeam());
        string(buffer, value.ruleId());
        string(buffer, value.descriptionTranslationKey());
        list(buffer, value.players(), PlayerGameViewCodec::finalPlayer);
    }

    private static GameResultView result(RegistryFriendlyByteBuf buffer) {
        return new GameResultView(string(buffer), string(buffer), string(buffer),
            list(buffer, PlayerGameViewCodec::finalPlayer));
    }

    private static void write(RegistryFriendlyByteBuf buffer, PlayerGameView view) {
        uuid(buffer, view.matchId());
        uuid(buffer, view.selfId());
        buffer.writeEnum(view.phase());
        buffer.writeVarInt(view.round());
        buffer.writeLong(view.ticksRemaining());
        string(buffer, view.ownRoleId());
        string(buffer, view.ownRoleName());
        string(buffer, view.ownRoleDescription());
        string(buffer, view.ownTeam());
        string(buffer, view.ownArchetype());
        buffer.writeVarInt(view.ownComplexity());
        buffer.writeVarInt(view.ownStability());
        buffer.writeVarInt(view.ownMimicry());
        list(buffer, view.ownWinConditions(), PlayerGameViewCodec::string);
        buffer.writeBoolean(view.alive());
        buffer.writeBoolean(view.nightComplete());
        buffer.writeVarInt(view.deadYesVotesRemaining());
        list(buffer, view.abilities(), PlayerGameViewCodec::ability);
        list(buffer, view.prompts(), PlayerGameViewCodec::prompt);
        list(buffer, view.knowledge(), PlayerGameViewCodec::knowledge);
        list(buffer, view.players(), PlayerGameViewCodec::player);
        list(buffer, view.publicActions(), PlayerGameViewCodec::publicAction);
        preset(buffer, view.publicPreset());
<<<<<<< HEAD
        list(buffer, view.possibleRoles(), PlayerGameViewCodec::role);
=======
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
        list(buffer, view.roleGuide(), PlayerGameViewCodec::roleGuide);
        optional(buffer, view.requiredPosition(), PlayerGameViewCodec::position);
        tableLayout(buffer, view.tableLayout());
        meeting(buffer, view.meeting());
        vote(buffer, view.vote());
        optional(buffer, view.result(), PlayerGameViewCodec::result);
    }

    private static PlayerGameView read(RegistryFriendlyByteBuf buffer) {
        return new PlayerGameView(uuid(buffer), uuid(buffer), buffer.readEnum(MatchPhase.class), buffer.readVarInt(), buffer.readLong(),
            string(buffer), string(buffer), string(buffer), string(buffer), string(buffer),
            buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), list(buffer, PlayerGameViewCodec::string),
            buffer.readBoolean(), buffer.readBoolean(), buffer.readVarInt(),
            list(buffer, PlayerGameViewCodec::ability), list(buffer, PlayerGameViewCodec::prompt),
            list(buffer, PlayerGameViewCodec::knowledge), list(buffer, PlayerGameViewCodec::player),
            list(buffer, PlayerGameViewCodec::publicAction), preset(buffer),
<<<<<<< HEAD
            list(buffer, PlayerGameViewCodec::role), list(buffer, PlayerGameViewCodec::roleGuide),
            optional(buffer, PlayerGameViewCodec::position),
=======
            list(buffer, PlayerGameViewCodec::roleGuide), optional(buffer, PlayerGameViewCodec::position),
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
            tableLayout(buffer), meeting(buffer), vote(buffer), optional(buffer, PlayerGameViewCodec::result));
    }
}
