package net.methanium.veiled.network;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;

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


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import io.netty.buffer.Unpooled;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.authoring.target.EditorTargetKind;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.network.payload.cartography.MapEditorActionPayload;
import net.methanium.veiled.network.payload.cartography.PathEditProtocol;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;

class MapEditorActionCodecTest {
    @Test
    void roundTripsEditorActionsAndTargets() {
        var house = new EditorTarget(EditorTargetKind.HOUSE, 3);
        var day = EditorTarget.daySpawn();
        var from = UUID.randomUUID();
        var to = UUID.randomUUID();
        var link = UUID.randomUUID();
        List<MapEditorAction> actions = List.of(
            new MapEditorAction.CreatePathPoint(from, 4.22, 88.5, -7.25),
            new MapEditorAction.ConnectPathPoints(link, from, to, net.methanium.veiled.map.navigation.PathLink.Direction.FORWARD),
            new MapEditorAction.ConnectPathPoints(link, to, from, net.methanium.veiled.map.navigation.PathLink.Direction.BOTH),
            new MapEditorAction.DeletePathPoint(from), new MapEditorAction.DeletePathLink(link),
            new MapEditorAction.MovePathPoint(from, -12.75, 88.5, -7.25),
            new MapEditorAction.SplitPathLink(link, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 6, 89, 3.25),
            new MapEditorAction.EditPathBinding(to, MapEditorAction.EditPathBinding.Mode.ADD, from),
            new MapEditorAction.EditPathBinding(to, MapEditorAction.EditPathBinding.Mode.REMOVE, from),
            new MapEditorAction.EditPathBinding(to, MapEditorAction.EditPathBinding.Mode.AUTOMATIC, null),
            new MapEditorAction.EditPathBinding(null, new net.methanium.veiled.map.navigation.DestinationKey("0".repeat(64)),
                MapEditorAction.EditPathBinding.Mode.AUTOMATIC, null),
            new MapEditorAction.Place(house), new MapEditorAction.Goto(day),
            new MapEditorAction.Resize(house, 2.5), new MapEditorAction.SetVerticalTolerance(house, 4.0),
            new MapEditorAction.Rotate(day, 90, -30), new MapEditorAction.Undo(), new MapEditorAction.Redo(),
            new MapEditorAction.AddSlot(), new MapEditorAction.InsertSlot(2),
            new MapEditorAction.RemoveSlot(1), new MapEditorAction.MoveSlot(1, 4),
            new MapEditorAction.SwapSlots(0, 2), new MapEditorAction.AddExecution(3),
            new MapEditorAction.RemoveExecution(0), new MapEditorAction.Save(),
             new MapEditorAction.SaveAndExit(), new MapEditorAction.Cancel(),
             new MapEditorAction.SaveDraft(), new MapEditorAction.SaveDraftAndExit(), new MapEditorAction.Exit(),
            new MapEditorAction.SetPlayAreaRadius(40), new MapEditorAction.SetPlayAreaCenter(),
            new MapEditorAction.SetVerticalBounds(-64, 319), new MapEditorAction.InspectAcoustic(),
            new MapEditorAction.SetDisplayName("Test village"),
             new MapEditorAction.SetGameDefault("morningTicks", "500"), new MapEditorAction.Clear(house),
             new MapEditorAction.MoveMapPage("base", 70),
             new MapEditorAction.EditPageWindow("base", new MapPageWindow(-32, 16, 512, 480), false),
             new MapEditorAction.PaintMapTerrain("base", List.of(new PixelSpan(0, 0, 32, 0xFFFFFFFF))),
             new MapEditorAction.StartWorldBrush("base", 0xFF493426, 3, false, false, Integer.MIN_VALUE, Integer.MAX_VALUE, CartographyPaintSource.MANUAL),
             new MapEditorAction.StartWorldBrush("base", 0xFF493426, 3, true, false, Integer.MIN_VALUE, Integer.MAX_VALUE, CartographyPaintSource.SURFACE),
             new MapEditorAction.StartWorldBrush("base", 0xFF493426, 3, false, true, -4, 8, CartographyPaintSource.BELOW_PLAYER));

        for (MapEditorAction action : actions) {
            var original = new MapEditorActionPayload(UUID.randomUUID(), 27, action);
            withPacketBuffer(buffer -> {
                MapEditorActionPayload.CODEC.encode(buffer, original);
                assertEquals(original, MapEditorActionPayload.CODEC.decode(buffer));
                if (action instanceof MapEditorAction.PathEdit) {
                    buffer.clear();
                    var request = new PathEditProtocol.Request("village", 63, false, original);
                    PathEditProtocol.Request.CODEC.encode(buffer, request);
                    assertEquals(request, PathEditProtocol.Request.CODEC.decode(buffer));
                }
            });
        }
    }

    @Test
    void rejectsNegativePageDestination() {
        withPacketBuffer(buffer -> {
            var action = new MapEditorActionPayload(UUID.randomUUID(), 27, new MapEditorAction.MoveMapPage("base", -1));
            MapEditorActionPayload.CODEC.encode(buffer, action);
            assertThrows(IllegalArgumentException.class, () -> MapEditorActionPayload.CODEC.decode(buffer));
        });
    }

    @Test
    void rejectsANonPathCommandBeforeReadingItsPayload() {
        withPacketBuffer(buffer -> {
            buffer.writeUtf("village");
            buffer.writeVarLong(63);
            buffer.writeBoolean(false);
            MapEditorActionPayload.CODEC.encode(buffer,
                new MapEditorActionPayload(UUID.randomUUID(), 27, new MapEditorAction.SetDisplayName("unused")));
            assertThrows(IllegalArgumentException.class, () -> PathEditProtocol.Request.CODEC.decode(buffer));
            assertEquals(7, buffer.readableBytes());
        });
    }

    private static void withPacketBuffer(Consumer<RegistryFriendlyByteBuf> test) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            test.accept(buffer);
        } finally {
            buffer.release();
        }
    }
}
