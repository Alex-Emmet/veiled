package net.methanium.veiled.network.codec.gameplay;

import static net.methanium.veiled.network.codec.common.BoundedCodecPrimitives.*;

import java.util.List;
import java.util.function.Function;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.ability.target.TargetLifeRequirement;
import net.methanium.veiled.game.mechanics.ability.target.TargetLifeView;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.network.codec.common.BoundedCodecPrimitives;
import net.methanium.veiled.network.codec.common.RuleConceptCodec;
import net.methanium.veiled.network.codec.gameplay.AbilityTargetCodec;
import net.methanium.veiled.network.view.gameplay.participant.AbilityView;
import net.methanium.veiled.network.view.gameplay.participant.BadTeamMemberView;
import net.methanium.veiled.network.view.gameplay.participant.LunaticDecisionView;
import net.methanium.veiled.network.view.gameplay.participant.PendingPromptView;
import net.methanium.veiled.network.view.gameplay.participant.ChoiceDeadlineView;
import net.methanium.veiled.network.view.gameplay.participant.ChoiceProgressView;
import net.methanium.veiled.network.view.gameplay.participant.ChoiceViewState;
import net.minecraft.network.RegistryFriendlyByteBuf;

final class ParticipantDetailCodec {
    private ParticipantDetailCodec() {}

    private static <T> List<T> list(RegistryFriendlyByteBuf buffer, Function<RegistryFriendlyByteBuf, T> reader) {
        return readList(buffer, reader, "Invalid view list size: ");
    }

    static void targetSpec(RegistryFriendlyByteBuf buffer, TargetSpec value) {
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

    static TargetSpec targetSpec(RegistryFriendlyByteBuf buffer) {
        return new TargetSpec(buffer.readEnum(TargetInputKind.class), buffer.readVarInt(), buffer.readVarInt(),
            buffer.readEnum(TargetLifeRequirement.class), buffer.readBoolean(), buffer.readEnum(TargetLifeView.class),
            list(buffer, in -> new net.methanium.veiled.game.mechanics.ability.target.TargetExclusion(uuid(in), string(in))),
            optional(buffer, in -> java.util.Set.copyOf(list(in, BoundedCodecPrimitives::string))));
    }

    static void ability(RegistryFriendlyByteBuf buffer, AbilityView value) {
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
        RuleConceptCodec.write(buffer, value.concepts());
    }

    static void lunaticDecision(RegistryFriendlyByteBuf buffer, LunaticDecisionView value) {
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

    static LunaticDecisionView lunaticDecision(RegistryFriendlyByteBuf buffer) {
        return new LunaticDecisionView(uuid(buffer), uuid(buffer), buffer.readVarInt(), buffer.readLong(),
            string(buffer), string(buffer), string(buffer), buffer.readEnum(NightDecisionState.class),
            buffer.readBoolean(), optional(buffer, AbilityTargetCodec.CODEC::decode), list(buffer, BoundedCodecPrimitives::uuid));
    }

    static AbilityView ability(RegistryFriendlyByteBuf buffer) {
        return new AbilityView(uuid(buffer), string(buffer), string(buffer), string(buffer), string(buffer), buffer.readVarInt(),
            targetSpec(buffer), optional(buffer, AbilityTargetCodec.CODEC::decode),
            buffer.readEnum(ChoiceRequirement.class), buffer.readEnum(NightDecisionState.class),
            buffer.readBoolean(), buffer.readBoolean(), buffer.readBoolean(), buffer.readVarInt(), RuleConceptCodec.read(buffer));
    }

    static void prompt(RegistryFriendlyByteBuf buffer, PendingPromptView value) {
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
        RuleConceptCodec.write(buffer, value.concepts());
        optional(buffer, value.progress(), (out, progress) -> {
            out.writeEnum(progress.state());
            optional(out, progress.acceptedTarget(), AbilityTargetCodec.CODEC::encode);
            BoundedCodecPrimitives.string(out, progress.timingTranslationKey());
            optional(out, progress.inputDeadline(), (deadlineOut, deadline) -> {
                deadlineOut.writeLong(deadline.sampledTick());
                deadlineOut.writeLong(deadline.remainingTicks());
                deadlineOut.writeBoolean(deadline.running());
                BoundedCodecPrimitives.string(deadlineOut, deadline.expiryTranslationKey());
            });
        });
    }

    static PendingPromptView prompt(RegistryFriendlyByteBuf buffer) {
        return new PendingPromptView(uuid(buffer), uuid(buffer), optional(buffer, BoundedCodecPrimitives::string),
            optional(buffer, BoundedCodecPrimitives::string), optional(buffer, BoundedCodecPrimitives::string),
            optional(buffer, BoundedCodecPrimitives::string), targetSpec(buffer),
            buffer.readEnum(PromptVisibility.class), buffer.readEnum(ChoiceRequirement.class),
            buffer.readLong(), buffer.readBoolean(), RuleConceptCodec.read(buffer),
            optional(buffer, in -> new ChoiceProgressView(in.readEnum(ChoiceViewState.class),
                optional(in, AbilityTargetCodec.CODEC::decode), BoundedCodecPrimitives.string(in),
                optional(in, deadlineIn -> new ChoiceDeadlineView(deadlineIn.readLong(), deadlineIn.readLong(),
                    deadlineIn.readBoolean(), BoundedCodecPrimitives.string(deadlineIn))))));
    }

    static void badTeamMember(RegistryFriendlyByteBuf buffer, BadTeamMemberView value) {
        uuid(buffer, value.playerId());
        buffer.writeEnum(value.archetype());
    }

    static BadTeamMemberView badTeamMember(RegistryFriendlyByteBuf buffer) {
        return new BadTeamMemberView(uuid(buffer), buffer.readEnum(RoleArchetype.class));
    }
}
