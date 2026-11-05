package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.netty.buffer.Unpooled;
import net.methanium.veiled.map.EditorTarget;
import net.methanium.veiled.map.EditorTargetKind;
import net.methanium.veiled.map.MapEditorAction;
import net.methanium.veiled.map.cartography.*;
import net.methanium.veiled.network.payload.cartography.MapEditorActionPayload;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;

class MapEditorActionCodecTest {
    @Test
    void roundTripsEditorActionsAndTargets() {
        var house = new EditorTarget(EditorTargetKind.HOUSE, 3);
        var day = EditorTarget.daySpawn();
        List<MapEditorAction> actions = List.of(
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
             new MapEditorAction.EditPageWindow("base", new MapPageWindow(-32, 16, 512, 480), false),
             new MapEditorAction.PaintMapTerrain("base", List.of(new PixelSpan(0, 0, 32, 0xFFFFFFFF))),
             new MapEditorAction.StartWorldBrush("base", 0xFF493426, 3, false, false, Integer.MIN_VALUE, Integer.MAX_VALUE, CartographyPaintSource.MANUAL),
             new MapEditorAction.StartWorldBrush("base", 0xFF493426, 3, true, false, Integer.MIN_VALUE, Integer.MAX_VALUE, CartographyPaintSource.SURFACE),
             new MapEditorAction.StartWorldBrush("base", 0xFF493426, 3, false, true, -4, 8, CartographyPaintSource.BELOW_PLAYER));

        for (MapEditorAction action : actions) {
            var original = new MapEditorActionPayload(UUID.randomUUID(), 27, action);
            RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
            try {
                MapEditorActionPayload.CODEC.encode(buffer, original);
                assertEquals(original, MapEditorActionPayload.CODEC.decode(buffer));
            } finally {
                buffer.release();
            }
        }
    }
}
