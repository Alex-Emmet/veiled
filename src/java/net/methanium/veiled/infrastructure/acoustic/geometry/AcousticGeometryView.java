package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public interface AcousticGeometryView extends AcousticCellSource {
    RoomMembership lookupRoom(BlockPos position);

    sealed interface RoomMembership permits KnownRoom, PendingRoom {}

    record KnownRoom(AcousticRoomId room) implements RoomMembership {
        public static final KnownRoom NONE = new KnownRoom(null);
    }

    enum PendingRoom implements RoomMembership { INSTANCE }

    enum Crossing { OPEN, CLOSED, PENDING }

    default Crossing publishedCrossing(BlockPos from, BlockPos to, Direction direction) {
        if (!(sampleAt(from) instanceof Ready source) || !(sampleAt(to) instanceof Ready target)) return Crossing.PENDING;
        var medium = PublishedAcousticGeometry.medium(source.type(), source.portal(), true);
        return medium != null && medium == PublishedAcousticGeometry.medium(target.type(), target.portal(), true)
            && !PublishedAcousticGeometry.blockedFaces(medium, source.portal()).blocks(direction)
            && !PublishedAcousticGeometry.blockedFaces(medium, target.portal()).blocks(direction.getOpposite())
            ? Crossing.OPEN : Crossing.CLOSED;
    }
}
