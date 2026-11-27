package net.methanium.veiled.network.codec.observer;

import net.methanium.veiled.game.session.state.*;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.history.action.ActionResolutionStatus;
import net.methanium.veiled.game.mechanics.meeting.voting.state.BaseVoteCause;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.network.codec.common.BoundedCodecPrimitives;
import net.methanium.veiled.network.view.observer.ObserverEvent;

public final class ObserverEventCodec {
    private ObserverEventCodec() {}

    public static void write(RegistryFriendlyByteBuf buffer, ObserverEvent event) {
        buffer.writeVarLong(event.factId()); buffer.writeVarInt(event.round()); buffer.writeEnum(event.phase());
        switch (event.detail()) {
            case ObserverEvent.LockedVote vote -> {
                buffer.writeVarInt(0); buffer.writeVarLong(vote.nominationId()); buffer.writeUUID(vote.voter());
                buffer.writeEnum(vote.shown()); buffer.writeVarLong(vote.sequence());
            }
            case ObserverEvent.Checkpoint checkpoint -> {
                buffer.writeVarInt(1); buffer.writeVarLong(checkpoint.nominationId());
                BoundedCodecPrimitives.list(buffer, checkpoint.rows(), (out, row) -> {
                    out.writeUUID(row.voter()); out.writeEnum(row.shown()); out.writeEnum(row.counted()); out.writeEnum(row.baseCause());
                    BoundedCodecPrimitives.list(out, row.changes(), BoundedCodecPrimitives::string);
                });
            }
            case ObserverEvent.Outcome outcome -> {
                buffer.writeVarInt(2); buffer.writeVarLong(outcome.nominationId()); buffer.writeUUID(outcome.nominee());
                buffer.writeVarInt(outcome.yesVotes()); buffer.writeVarInt(outcome.requiredVotes());
                buffer.writeBoolean(outcome.qualified()); buffer.writeVarInt(outcome.placementScore()); buffer.writeEnum(outcome.board());
            }
            case ObserverEvent.Interrupted interrupted -> { buffer.writeVarInt(3); buffer.writeVarLong(interrupted.nominationId()); }
            case ObserverEvent.ActionResolution action -> {
                buffer.writeVarInt(4); buffer.writeUUID(action.executionId()); buffer.writeUUID(action.actor());
                buffer.writeUtf(action.abilityId()); buffer.writeEnum(action.status());
                buffer.writeBoolean(action.interruptedAfterEffects());
            }
        }
    }

    public static ObserverEvent read(RegistryFriendlyByteBuf buffer) {
        long id = buffer.readVarLong(); int round = buffer.readVarInt(); MatchPhase phase = buffer.readEnum(MatchPhase.class);
        ObserverEvent.Detail detail = switch (buffer.readVarInt()) {
            case 0 -> new ObserverEvent.LockedVote(buffer.readVarLong(), buffer.readUUID(), buffer.readEnum(VoteIntent.class), buffer.readVarLong());
            case 1 -> new ObserverEvent.Checkpoint(buffer.readVarLong(), BoundedCodecPrimitives.readList(buffer, in ->
                new ObserverEvent.Row(in.readUUID(), in.readEnum(VoteIntent.class), in.readEnum(EffectiveVoteState.class),
                    in.readEnum(BaseVoteCause.class), BoundedCodecPrimitives.readList(in, BoundedCodecPrimitives::string, "Invalid vote changes: ")),
                "Invalid checkpoint rows: "));
            case 2 -> new ObserverEvent.Outcome(buffer.readVarLong(), buffer.readUUID(), buffer.readVarInt(), buffer.readVarInt(),
                buffer.readBoolean(), buffer.readVarInt(), buffer.readEnum(ObserverEvent.BoardDisposition.class));
            case 3 -> new ObserverEvent.Interrupted(buffer.readVarLong());
            case 4 -> new ObserverEvent.ActionResolution(buffer.readUUID(), buffer.readUUID(), buffer.readUtf(),
                buffer.readEnum(ActionResolutionStatus.class), buffer.readBoolean());
            default -> throw new IllegalArgumentException("Invalid observer event kind");
        };
        return new ObserverEvent(id, round, phase, detail);
    }
}
