package net.methanium.veiled.map.authoring;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.authoring.target.EditorTargets;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.validation.GameConfigValidator;
import net.methanium.veiled.server.runtime.VeiledOperationException;

final class MapEditorGeometryCommands {
    private final MapEditorService owner;
    private final EditorRuntimeRegistry editorWorlds;
    MapEditorGeometryCommands(MapEditorService owner) {
        this.owner = owner;
        this.editorWorlds = owner.editorWorlds;
    }
    void setVerticalTolerance(ServerPlayer admin, EditorTarget target, double tolerance) {
        if (!Double.isFinite(tolerance) || tolerance <= 0) {
            throw VeiledOperationException.translated("error.veiled.map.tolerance_invalid", tolerance);
        }
        PositionRegion old = requireTarget(admin, target);
        owner.mutate(admin, draft -> EditorTargets.set(draft, target,
            new PositionRegion(new PositionTarget(old.anchor(), old.radius(), tolerance))));
    }
    void setVerticalBounds(ServerPlayer admin, int minY, int maxY) {
        editorWorlds.requireCurrent(admin);
        if (minY < admin.level().getMinY() || maxY > admin.level().getMaxY() || maxY < minY) {
            throw VeiledOperationException.translated("error.veiled.map.vertical_bounds_invalid", minY, maxY,
                admin.level().getMinY(), admin.level().getMaxY());
        }
        owner.mutate(admin, draft -> draft.setVerticalBounds(new VerticalPlayBounds(minY, maxY)));
    }
    void place(ServerPlayer admin, EditorTarget target) {
        editorWorlds.requireCurrent(admin);
        PositionRegion old = EditorTargets.get(owner.draft(admin), target);
        PositionRegion placed = old == null ? fromPlayer(admin, 1.5)
            : new PositionRegion(new PositionTarget(
                new PositionAnchor(admin.getX(), admin.getY(), admin.getZ(), old.yaw(), old.pitch()),
                old.radius(), old.target().verticalTolerance()));
        placeTarget(admin, target, placed);
    }
    void clearTarget(ServerPlayer admin, EditorTarget target) {
        EditorTargets.get(owner.draft(admin), target);
        owner.mutate(admin, value -> EditorTargets.set(value, target, null));
    }
    PositionRegion requireTarget(ServerPlayer admin, EditorTarget target) {
        MapDraft value = owner.draft(admin);
        PositionRegion region = EditorTargets.get(value, target);
        if (region == null) throw VeiledOperationException.translated("error.veiled.map.target_not_placed", target.validationPath());
        return region;
    }
    void setDaySpawn(ServerPlayer admin, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        owner.mutate(admin, draft -> { draft.setDaySpawn(placed); draft.expandVerticalBoundsFor(placed); });
    }
    void setMeetingArea(ServerPlayer admin, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        owner.mutate(admin, draft -> { draft.setMeetingArea(placed); draft.expandVerticalBoundsFor(placed); });
    }
    void setDisplayName(ServerPlayer admin, String name) { owner.mutate(admin, draft -> draft.setDisplayName(name)); }
    void setGameDefaults(ServerPlayer admin, GameConfig config) {
        GameConfigValidator.validate(config);
        owner.mutate(admin, draft -> draft.setGameDefaults(config));
    }
    void setGameDefault(ServerPlayer admin, String setting, String value) {
        var definition = net.methanium.veiled.config.settings.GameSettingCatalog.require(setting);
        setGameDefaults(admin, definition.set(owner.draft(admin).gameDefaults(), value));
    }
    void setMapRadius(ServerPlayer admin, double radius) {
        if (!Double.isFinite(radius) || radius < 0.1) {
            throw VeiledOperationException.translated("error.veiled.map.radius_invalid", radius);
        }
        if (owner.draft(admin).playArea() == null) editorWorlds.requireCurrent(admin);
        owner.mutate(admin, draft -> {
            PlayArea area = draft.playArea();
            if (area != null && !(area instanceof CircularPlayArea)) throw new IllegalArgumentException("Radius applies only to circular play areas");
            draft.setPlayArea(new CircularPlayArea(area == null ? admin.getX() : area.centerX(),
                area == null ? admin.getZ() : area.centerZ(), radius));
        });
    }
    void setPlayAreaCenter(ServerPlayer admin) {
        editorWorlds.requireCurrent(admin);
        MapDraft draft = owner.draft(admin);
        PlayArea area = draft.playArea();
        if (area == null) throw VeiledOperationException.translated("error.veiled.map.set_play_area_first");
        owner.mutate(admin, value -> value.setPlayArea(area.translated(admin.getX() - area.centerX(), admin.getZ() - area.centerZ())));
    }
    int addSlot(ServerPlayer admin) {
        MapDraft draft = owner.draft(admin);
        owner.mutatePositionalStructure(admin, MapDraft::addPlayerSlot);
        return draft.playerSlots().size() - 1;
    }
    void removeSlot(ServerPlayer admin, int index) {
        owner.mutatePositionalStructure(admin, draft -> draft.removePlayerSlot(index));
    }
    void moveSlot(ServerPlayer admin, int from, int to) {
        owner.mutatePositionalStructure(admin, draft -> draft.moveSlot(from, to));
    }
    void setSlotHouse(ServerPlayer admin, int index, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        owner.mutate(admin, draft -> { draft.setSlotHouse(index, placed); draft.expandVerticalBoundsFor(placed); });
    }
    void clearSlotHouse(ServerPlayer admin, int index) { owner.mutate(admin, draft -> draft.setSlotHouse(index, null)); }
    void setSlotSeat(ServerPlayer admin, int index, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        owner.mutate(admin, draft -> { draft.setSlotMeetingSeat(index, placed); draft.expandVerticalBoundsFor(placed); });
    }
    void clearSlotSeat(ServerPlayer admin, int index) { owner.mutate(admin, draft -> draft.setSlotMeetingSeat(index, null)); }
    void addExecutionPosition(ServerPlayer admin, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        owner.mutatePositionalStructure(admin, draft -> { draft.addExecutionPosition(placed); draft.expandVerticalBoundsFor(placed); });
    }
    void clearExecutionPositions(ServerPlayer admin) {
        owner.mutatePositionalStructure(admin, MapDraft::clearExecutionPositions);
    }
    void setExecutionPosition(ServerPlayer admin, int index, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        owner.mutate(admin, draft -> { draft.setExecutionPosition(index, placed); draft.expandVerticalBoundsFor(placed); });
    }
    void removeExecutionPosition(ServerPlayer admin, int index) {
        owner.mutatePositionalStructure(admin, draft -> draft.removeExecutionPosition(index));
    }
    void insertSlot(ServerPlayer admin, int index) {
        owner.mutatePositionalStructure(admin, draft -> draft.insertPlayerSlot(index));
    }
    void swapSlots(ServerPlayer admin, int first, int second) {
        owner.mutatePositionalStructure(admin, draft -> draft.swapPlayerSlots(first, second));
    }
    void resize(ServerPlayer admin, EditorTarget target, double radius) {
        PositionRegion old = requireTarget(admin, target);
        owner.mutate(admin, draft -> EditorTargets.set(draft, target, new PositionRegion(new PositionTarget(old.anchor(), radius, old.target().verticalTolerance()))));
    }
    void rotate(ServerPlayer admin, EditorTarget target, float yaw, float pitch) {
        PositionRegion old = requireTarget(admin, target);
        if (pitch < -90 || pitch > 90) throw VeiledOperationException.translated("error.veiled.map.pitch_invalid", pitch);
        owner.mutate(admin, draft -> EditorTargets.set(draft, target, new PositionRegion(new PositionTarget(
            new PositionAnchor(old.x(), old.y(), old.z(), yaw, pitch), old.radius(), old.target().verticalTolerance()))));
    }
    void moveMarker(ServerPlayer admin, EditorTarget target) {
        editorWorlds.requireCurrent(admin);
        PositionRegion old = requireTarget(admin, target);
        PositionAnchor anchor = new PositionAnchor(admin.getX(), admin.getY(), admin.getZ(), old.yaw(), old.pitch());
        PositionRegion placed = new PositionRegion(new PositionTarget(anchor, old.radius(), old.target().verticalTolerance()));
        placeTarget(admin, target, placed);
    }
    private void placeTarget(ServerPlayer admin, EditorTarget target, PositionRegion placed) {
        owner.mutate(admin, draft -> {
            EditorTargets.set(draft, target, placed);
            draft.expandVerticalBoundsFor(placed);
        });
    }

    void gotoMarker(ServerPlayer admin, EditorTarget target) {
        PositionRegion region = requireTarget(admin, target);
        net.methanium.veiled.server.connection.MinecraftPlayerAdapter.teleport(admin, editorWorlds.require(admin.getUUID()).level(), region);
    }
    void gotoPosition(ServerPlayer admin, BlockPos pos) {
        var level = editorWorlds.require(admin.getUUID()).level();
        // The floor of a slab or carpet lies inside its own block.
        int y = level.getBlockState(pos).getCollisionShape(level, pos).isEmpty() ? pos.getY() : pos.getY() + 1;
        net.methanium.veiled.server.connection.MinecraftPlayerAdapter.teleport(admin, level,
            new PositionRegion(pos.getX() + .5, y, pos.getZ() + .5, admin.getYRot(), admin.getXRot(), 1));
    }
    PositionRegion fromPlayer(ServerPlayer player, double radius) {
        editorWorlds.requireCurrent(player);
        return new PositionRegion(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot(), radius);
    }
}
