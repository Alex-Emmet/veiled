package net.methanium.veiled.map.authoring;

import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.navigation.PathPointPlacement;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

final class MapEditorPathCommands {
    private final MapEditorService owner;

    MapEditorPathCommands(MapEditorService owner) {
        this.owner = owner;
    }

    void create(ServerPlayer editor, MapEditorAction.CreatePathPoint action) {
        owner.editorWorlds.requireCurrent(editor);
        var point = new PathPoint(action.pointId(), action.x(), action.y(), action.z());
        var feet = new Vec3(point.x(), point.y(), point.z());
        owner.mutate(editor, draft -> {
            var paths = draft.paths();
            if (paths.points().contains(point)) return;
            double range = PathPointPlacement.RANGE + 6;
            if (editor.getEyePosition().distanceToSqr(feet) > range * range
                    || !PathPointPlacement.supported(editor.level(), PathPointPlacement.boundary(draft.playArea()), draft.verticalBounds(), feet))
                throw VeiledOperationException.translated("error.veiled.map.path_point_invalid");
            draft.setPaths(paths.addPoint(point));
        });
    }

    void connect(ServerPlayer editor, MapEditorAction.ConnectPathPoints action) {
        owner.editorWorlds.requireCurrent(editor);
        var link = new PathLink(action.linkId(), action.fromId(), action.toId(), action.direction());
        owner.mutate(editor, draft -> {
            var paths = draft.paths();
            for (var existing : paths.links()) {
                if (existing.touches(link.fromId()) && existing.touches(link.toId())) {
                    if (existing.direction() == link.direction() && existing.fromId().equals(link.fromId())) return;
                    throw VeiledOperationException.translated("error.veiled.map.path_link_direction");
                }
            }
            draft.setPaths(paths.addLink(link));
        });
    }

    void deletePoint(ServerPlayer editor, MapEditorAction.DeletePathPoint action) {
        owner.editorWorlds.requireCurrent(editor);
        owner.mutate(editor, draft -> draft.setPaths(draft.paths().withoutPoint(action.pointId())));
    }

    void deleteLink(ServerPlayer editor, MapEditorAction.DeletePathLink action) {
        owner.editorWorlds.requireCurrent(editor);
        owner.mutate(editor, draft -> draft.setPaths(draft.paths().withoutLink(action.linkId())));
    }
}
