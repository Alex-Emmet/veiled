package net.methanium.veiled.map;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorDocument;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PositionRegion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigEditor;
import net.methanium.veiled.config.settings.GameSettingKey;

final class MapDraftSlotTest {
    @Test
    void slotsCanBeCompletedIndependentlyOfCaptureOrder() {
        MapDraft draft = draft();
        draft.addPlayerSlot();
        draft.addPlayerSlot();

        PositionRegion house = region(1);
        PositionRegion seat = region(2);
        draft.setSlotHouse(0, house);
        draft.setSlotMeetingSeat(0, seat);

        assertEquals(house.target(), draft.playerSlots().get(0).house().target());
        assertEquals(seat, draft.playerSlots().get(0).meetingSeat());
    }

    @Test
    void clearingHouseKeepsSeat() {
        MapDraft draft = draft();
        draft.addPlayerSlot();
        PositionRegion seat = region(2);
        draft.setSlotHouse(0, region(1));
        draft.setSlotMeetingSeat(0, seat);

        draft.setSlotHouse(0, null);

        assertNull(draft.playerSlots().get(0).house());
        assertEquals(seat, draft.playerSlots().get(0).meetingSeat());
    }

    @Test
    void removingSlotDeletesBothPositions() {
        MapDraft draft = draft();
        draft.addPlayerSlot();
        draft.setSlotHouse(0, region(1));
        draft.setSlotMeetingSeat(0, region(2));

        draft.removePlayerSlot(0);

        assertEquals(0, draft.playerSlots().size());
    }

    @Test
    void movingSlotKeepsHouseAndSeatPaired() {
        MapDraft draft = draft();
        draft.addPlayerSlot();
        draft.addPlayerSlot();
        draft.setSlotHouse(0, region(1));
        draft.setSlotMeetingSeat(0, region(2));
        draft.setSlotHouse(1, region(3));
        draft.setSlotMeetingSeat(1, region(4));

        draft.moveSlot(0, 1);

        assertEquals(region(3).target(), draft.playerSlots().get(0).house().target());
        assertEquals(region(4), draft.playerSlots().get(0).meetingSeat());
        assertEquals(region(1).target(), draft.playerSlots().get(1).house().target());
        assertEquals(region(2), draft.playerSlots().get(1).meetingSeat());
    }

    @Test
    void houseIdentitySurvivesMovementAndSlotReorderingAndChangesAfterDeletion() {
        var draft = draft();
        draft.addPlayerSlot();
        draft.addPlayerSlot();
        draft.setSlotHouse(0, region(1));
        var houseId = draft.playerSlots().getFirst().house().objectId();

        draft.moveSlot(0, 1);
        draft.setSlotHouse(1, region(3));
        assertEquals(houseId, draft.playerSlots().get(1).house().objectId());

        draft.setSlotHouse(1, null);
        draft.setSlotHouse(1, region(3));
        assertNotEquals(houseId, draft.playerSlots().get(1).house().objectId());
    }

    @Test
    void invalidMoveLeavesSlotsUnchanged() {
        MapDraft draft = draft();
        draft.addPlayerSlot();
        draft.setSlotHouse(0, region(1));

        assertThrows(IllegalArgumentException.class, () -> draft.moveSlot(0, 1));

        assertEquals(region(1).target(), draft.playerSlots().get(0).house().target());
    }

    @Test
    void editorUndoAndRedoRestoreSlotState() {
        MapDraft draft = draft();
        MapEditorDocument session = new MapEditorDocument(draft);
        session.mutate(MapDraft::addPlayerSlot);

        session.undo();
        assertEquals(0, draft.playerSlots().size());

        session.redo();
        assertEquals(1, draft.playerSlots().size());
    }

    @Test
    void editorUndoAndRedoRestoreGameDefaults() {
        MapDraft draft = draft();
        GameConfig before = draft.gameDefaults();
        GameConfig changed = GameConfigEditor.set(before, GameSettingKey.FREE_DAY_TICKS, "9000");
        MapEditorDocument session = new MapEditorDocument(draft);
        session.mutate(value -> value.setGameDefaults(changed));

        assertEquals(changed, draft.gameDefaults());
        session.undo();
        assertEquals(before, draft.gameDefaults());
        session.redo();
        assertEquals(changed, draft.gameDefaults());
    }

    @Test
    void emptySlotIdentitySurvivesCaptureClearReorderAndHistory() {
        var draft = draft();
        draft.addPlayerSlot();
        draft.insertPlayerSlot(1);
        var identity = draft.playerSlots().getFirst().rowId();
        var snapshot = draft.snapshot();
        draft.setSlotHouse(0, region(1));
        draft.setSlotMeetingSeat(0, region(2));
        draft.setSlotHouse(0, null);
        draft.setSlotMeetingSeat(0, null);
        draft.moveSlot(0, 1);
        assertEquals(identity, draft.playerSlots().get(1).rowId());
        draft.swapPlayerSlots(0, 1);
        assertEquals(identity, draft.playerSlots().getFirst().rowId());
        draft.restore(snapshot);
        assertEquals(identity, draft.playerSlots().getFirst().rowId());
        draft.removePlayerSlot(0);
        draft.insertPlayerSlot(0);
        assertNotEquals(identity, draft.playerSlots().getFirst().rowId());
    }

    private static MapDraft draft() {
        return new MapDraft("test", "Test", "minecraft:overworld", new CircularPlayArea(0, 0, 20));
    }

    private static PositionRegion region(double x) {
        return new PositionRegion(x, 0, 0, 0, 0, 1);
    }
}
