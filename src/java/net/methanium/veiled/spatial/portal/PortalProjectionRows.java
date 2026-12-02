package net.methanium.veiled.spatial.portal;

import java.io.IOException;
import java.util.ArrayList;
import net.methanium.veiled.network.payload.gameplay.spatial.PortalInteractionSnapshotPayload;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address;
import net.methanium.veiled.spatial.portal.PortalProjectionPage.Kind;
import net.methanium.veiled.spatial.portal.PortalProjectionPage.Row;

public final class PortalProjectionRows {
    private PortalProjectionRows() {}

    public static byte[] encode(PortalInteractionSnapshotPayload snapshot, Address address, Kind kind) throws IOException {
        return encode(PortalProjectionSnapshot.capture(snapshot), address, kind);
    }

    public static byte[] encode(PortalProjectionSnapshot snapshot, Address address, Kind kind) throws IOException {
        return encode(snapshot.doors().stream().filter(door -> Address.containing(door.lowerPosition()).equals(address)).toList(), kind);
    }

    public static byte[] encode(java.util.List<PortalInteractionSnapshotPayload.DoorInteractionRule> doors, Kind kind) throws IOException {
        var rows = new ArrayList<Row>();
        for (var door : doors) {
            switch (kind) {
                case GEOMETRY -> rows.add(Row.geometry(door.lowerPosition(), door.exterior(), door.closedPanelFace()));
                case POLICY -> rows.add(new Row(door.lowerPosition(), null, null,
                    1 | (door.interiorRoomOwned() ? 2 : 0) | (door.exteriorRoomOwned() ? 4 : 0) | (door.breached() ? 8 : 0)));
                case OVERLAY -> {
                    if (door.ownerOverride()) rows.add(new Row(door.lowerPosition(), null, null, 1));
                }
            }
        }
        rows.sort(java.util.Comparator.comparing(Row::lower));
        return PortalProjectionPage.encode(kind, rows);
    }
}
