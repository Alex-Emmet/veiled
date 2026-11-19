package net.methanium.veiled.network.payload.gameplay.spatial;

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


import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record PortalInteractionSnapshotPayload(UUID matchId, Identifier dimension, long revision,
        MatchPhase phase, boolean nightLocked, boolean administratorBypass, List<DoorInteractionRule> doors)
        implements CustomPacketPayload {
    public static final Type<PortalInteractionSnapshotPayload> TYPE = new Type<>(Veiled.id("portal_interaction_snapshot"));
    private static final int MAX_DOORS = 4096;
    public static final StreamCodec<RegistryFriendlyByteBuf, PortalInteractionSnapshotPayload> CODEC = StreamCodec.of(
        PortalInteractionSnapshotPayload::write, PortalInteractionSnapshotPayload::read);

    public PortalInteractionSnapshotPayload {
        if (matchId == null || dimension == null || phase == null || revision < 0 || doors.size() > MAX_DOORS)
            throw new IllegalArgumentException("Invalid portal interaction snapshot");
        doors = List.copyOf(doors);
        if (doors.stream().map(DoorInteractionRule::lowerPosition).distinct().count() != doors.size())
            throw new IllegalArgumentException("Duplicate door policy entry");
    }

    private static void write(RegistryFriendlyByteBuf buf, PortalInteractionSnapshotPayload value) {
        buf.writeUUID(value.matchId()); buf.writeIdentifier(value.dimension()); buf.writeVarLong(value.revision());
        buf.writeVarInt(value.phase().ordinal()); buf.writeBoolean(value.nightLocked());
        buf.writeBoolean(value.administratorBypass()); buf.writeVarInt(value.doors().size());
        for (var door : value.doors()) {
            buf.writeBlockPos(door.lowerPosition()); buf.writeVarInt(door.exterior().ordinal());
            buf.writeVarInt(door.closedPanelFace().ordinal()); buf.writeBoolean(door.ownerOverride());
            buf.writeBoolean(door.interiorRoomOwned()); buf.writeBoolean(door.exteriorRoomOwned());
            buf.writeBoolean(door.breached());
        }
    }

    private static PortalInteractionSnapshotPayload read(RegistryFriendlyByteBuf buf) {
        UUID match = buf.readUUID(); Identifier dimension = buf.readIdentifier(); long revision = buf.readVarLong();
        int phaseId = buf.readVarInt();
        if (phaseId < 0 || phaseId >= MatchPhase.values().length) throw new IllegalArgumentException("Invalid match phase");
        boolean locked = buf.readBoolean(), admin = buf.readBoolean(); int size = buf.readVarInt();
        if (size < 0 || size > MAX_DOORS) throw new IllegalArgumentException("Invalid door policy length");
        List<DoorInteractionRule> doors = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            BlockPos pos = buf.readBlockPos(); int exterior = buf.readVarInt(), panel = buf.readVarInt();
            if (exterior < 0 || exterior >= Direction.values().length || panel < 0 || panel >= Direction.values().length)
                throw new IllegalArgumentException("Invalid door policy direction");
            doors.add(new DoorInteractionRule(pos, Direction.values()[exterior], Direction.values()[panel],
                buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), buf.readBoolean()));
        }
        return new PortalInteractionSnapshotPayload(match, dimension, revision, MatchPhase.values()[phaseId], locked, admin, doors);
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    public record DoorInteractionRule(BlockPos lowerPosition, Direction exterior, Direction closedPanelFace,
            boolean ownerOverride, boolean interiorRoomOwned, boolean exteriorRoomOwned, boolean breached) {
        public DoorInteractionRule {
            lowerPosition = lowerPosition.immutable();
            if (exterior == null || closedPanelFace == null || !exterior.getAxis().isHorizontal()
                    || !closedPanelFace.getAxis().isHorizontal() || exterior.getAxis() != closedPanelFace.getAxis())
                throw new IllegalArgumentException("Invalid door interaction rule");
        }
    }
}
