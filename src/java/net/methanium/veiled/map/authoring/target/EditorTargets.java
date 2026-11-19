package net.methanium.veiled.map.authoring.target;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.model.position.PositionRegion;

import net.methanium.veiled.server.runtime.VeiledOperationException;

public final class EditorTargets {
    private EditorTargets() {}

    public static PositionRegion get(MapDraft draft, EditorTarget target) {
        validate(draft, target);
        return switch (target.kind()) {
            case DAY_SPAWN -> draft.daySpawn();
            case MEETING_AREA -> draft.meetingArea();
            case HOUSE -> draft.playerSlots().get(target.index()).house();
            case SEAT -> draft.playerSlots().get(target.index()).meetingSeat();
            case EXECUTION -> draft.executionPositions().get(target.index());
        };
    }

    public static void set(MapDraft draft, EditorTarget target, PositionRegion region) {
        validate(draft, target);
        switch (target.kind()) {
            case DAY_SPAWN -> draft.setDaySpawn(region);
            case MEETING_AREA -> draft.setMeetingArea(region);
            case HOUSE -> draft.setSlotHouse(target.index(), region);
            case SEAT -> draft.setSlotMeetingSeat(target.index(), region);
            case EXECUTION -> draft.setExecutionPosition(target.index(), region);
        }
    }

    public static boolean exists(MapDraft draft, EditorTarget target) {
        try {
            validate(draft, target);
            return true;
        } catch (VeiledOperationException ignored) {
            return false;
        }
    }

    private static void validate(MapDraft draft, EditorTarget target) {
        if (target.kind() == EditorTargetKind.HOUSE || target.kind() == EditorTargetKind.SEAT) {
            if (target.index() >= draft.playerSlots().size()) {
                throw VeiledOperationException.translated("error.veiled.map.player_slot_missing", target.index());
            }
        } else if (target.kind() == EditorTargetKind.EXECUTION
                && target.index() >= draft.executionPositions().size()) {
            throw VeiledOperationException.translated("error.veiled.map.execution_position_missing", target.index());
        }
    }
}
