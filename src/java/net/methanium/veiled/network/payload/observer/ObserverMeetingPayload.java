package net.methanium.veiled.network.payload.observer;

import java.util.ArrayList;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.mechanics.meeting.MeetingDisplaySnapshot;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.network.codec.gameplay.PlayerGameViewCodec;
import net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ObserverMeetingPayload(UUID roomEpoch, UUID observerSessionId, long meetingRevision,
        PublicMatchView publicView, MeetingDisplaySnapshot meeting, long eventRevision,
        java.util.List<net.methanium.veiled.network.view.observer.ObserverEvent> events) implements CustomPacketPayload {
    public ObserverMeetingPayload {
        Objects.requireNonNull(roomEpoch);
        Objects.requireNonNull(observerSessionId);
        Objects.requireNonNull(publicView);
        if (meetingRevision < 0 || eventRevision < 0) throw new IllegalArgumentException("Negative observer revision");
        events = java.util.List.copyOf(events);
        if (events.size() > 128) throw new IllegalArgumentException("Too many observer events");
    }
    public static final Type<ObserverMeetingPayload> TYPE = new Type<>(Veiled.id("observer_meeting_v3"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ObserverMeetingPayload> CODEC = StreamCodec.of(
        (buffer, value) -> {
            buffer.writeUUID(value.roomEpoch());
            buffer.writeUUID(value.observerSessionId());
            buffer.writeVarLong(value.meetingRevision());
            PlayerGameViewCodec.PUBLIC_CODEC.encode(buffer, value.publicView());
            buffer.writeVarLong(value.eventRevision());
            net.methanium.veiled.network.codec.common.BoundedCodecPrimitives.list(buffer, value.events(),
                net.methanium.veiled.network.codec.observer.ObserverEventCodec::write);
            var meeting = value.meeting();
            buffer.writeBoolean(meeting != null);
            if (meeting == null) return;
            buffer.writeVarLong(meeting.nominationId());
            buffer.writeUUID(meeting.nominee());
            buffer.writeVarInt(meeting.order().size());
            meeting.order().forEach(buffer::writeUUID);
            buffer.writeVarInt(meeting.lockedVotes().size());
            meeting.lockedVotes().forEach(vote -> { buffer.writeUUID(vote.voter()); buffer.writeEnum(vote.intent()); });
            buffer.writeBoolean(meeting.currentVoter() != null);
            if (meeting.currentVoter() != null) buffer.writeUUID(meeting.currentVoter());
            buffer.writeVarLong(meeting.turnTicksRemaining());
            buffer.writeBoolean(meeting.settling());
        }, buffer -> {
            UUID room = buffer.readUUID(), association = buffer.readUUID();
            long revision = buffer.readVarLong();
            var view = PlayerGameViewCodec.PUBLIC_CODEC.decode(buffer);
            long eventRevision = buffer.readVarLong();
            var events = net.methanium.veiled.network.codec.common.BoundedCodecPrimitives.readList(buffer,
                net.methanium.veiled.network.codec.observer.ObserverEventCodec::read, "Invalid observer event count: ");
            MeetingDisplaySnapshot meeting = null;
            if (buffer.readBoolean()) {
                long nomination = buffer.readVarLong();
                UUID nominee = buffer.readUUID();
                var order = new ArrayList<UUID>();
                for (int count = count(buffer); count > 0; count--) order.add(buffer.readUUID());
                var votes = new ArrayList<MeetingDisplaySnapshot.ShownVote>();
                for (int count = count(buffer); count > 0; count--)
                    votes.add(new MeetingDisplaySnapshot.ShownVote(buffer.readUUID(), buffer.readEnum(VoteIntent.class)));
                UUID current = buffer.readBoolean() ? buffer.readUUID() : null;
                meeting = new MeetingDisplaySnapshot(nomination, nominee, order, votes, current,
                    buffer.readVarLong(), buffer.readBoolean());
            }
            return new ObserverMeetingPayload(room, association, revision, view, meeting, eventRevision, events);
        });
    private static int count(RegistryFriendlyByteBuf buffer) {
        int count = buffer.readVarInt();
        if (count < 0 || count > 4096) throw new IllegalArgumentException("Invalid observer ballot count");
        return count;
    }
    @Override public Type<ObserverMeetingPayload> type() { return TYPE; }
}
