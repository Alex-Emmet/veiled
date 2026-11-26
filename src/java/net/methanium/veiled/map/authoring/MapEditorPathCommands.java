package net.methanium.veiled.map.authoring;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathDestinationBinding;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.navigation.PathPointPlacement;
import net.methanium.veiled.map.persistence.LegacySourceReader;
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
        owner.mutate(editor, draft -> {
            var paths = draft.paths();
            if (paths.points().contains(point)) return;

            requirePlacement(editor, draft, point);
            draft.setPaths(paths.addPoint(point));
        });
    }

    void move(ServerPlayer editor, MapEditorAction.MovePathPoint action) {
        owner.editorWorlds.requireCurrent(editor);
        var moved = new PathPoint(action.pointId(), action.x(), action.y(), action.z());
        owner.mutate(editor, draft -> {
            var paths = draft.paths();
            if (paths.requirePoint(moved.id()).equals(moved)) return;

            requirePlacement(editor, draft, moved);
            draft.setPaths(paths.withMovedPoint(moved));
        });
    }

    void split(ServerPlayer editor, MapEditorAction.SplitPathLink action) {
        owner.editorWorlds.requireCurrent(editor);
        var inserted = new PathPoint(action.pointId(), action.x(), action.y(), action.z());
        owner.mutate(editor, draft -> {
            requirePlacement(editor, draft, inserted);
            draft.setPaths(draft.paths().splitLink(action.linkId(), inserted, action.firstLinkId(), action.secondLinkId()));
        });
    }

    void validatePlacement(ServerPlayer editor, MapDraft draft, MapEditorAction.PathEdit action) {
        switch (action) {
            case MapEditorAction.CreatePathPoint(var id, var x, var y, var z) ->
                requirePlacement(editor, draft, new PathPoint(id, x, y, z));
            case MapEditorAction.MovePathPoint(var id, var x, var y, var z) ->
                requirePlacement(editor, draft, new PathPoint(id, x, y, z));
            case MapEditorAction.SplitPathLink(var link, var id, var first, var second, var x, var y, var z) ->
                requirePlacement(editor, draft, new PathPoint(id, x, y, z));
            default -> { }
        }
    }

    private static void requirePlacement(ServerPlayer editor, MapDraft draft, PathPoint point) {
        var feet = new Vec3(point.x(), point.y(), point.z());
        double range = PathPointPlacement.RANGE + 6;
        if (editor.getEyePosition().distanceToSqr(feet) > range * range
                || !PathPointPlacement.supported(editor.level(), PathPointPlacement.boundary(draft.playArea(), draft.boundaryContract()), draft.verticalBounds(), feet)) {
            throw VeiledOperationException.translated("error.veiled.map.path_point_invalid");
        }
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

    void editBinding(ServerPlayer editor, MapEditorAction.EditPathBinding action) {
        owner.editorWorlds.requireCurrent(editor);
        owner.mutate(editor, draft -> {
            var paths = draft.paths();
            var destinations = LegacySourceReader.destinations(draft.build(0));
            var target = destinations.stream().filter(value -> value.id().equals(action.objectId())).findFirst().orElse(null);
            var existing = paths.destinationBindings().stream()
                .filter(binding -> action.objectId() == null
                    ? binding.objectId() == null && binding.destination().equals(action.unresolved())
                    : action.objectId().equals(binding.objectId()))
                .findFirst().orElse(null);
            if (action.mode() == MapEditorAction.EditPathBinding.Mode.AUTOMATIC) {
                if (existing != null) draft.setPaths(paths.editBinding(existing, null));
                return;
            }
            if (target == null) throw VeiledOperationException.translated("error.veiled.map.path_binding_destination");

            var approvals = new ArrayList<>(existing == null ? List.<UUID>of() : existing.pointIds());
            switch (action.mode()) {
                case REPLACE -> {
                    paths.requirePoint(action.pointId());
                    approvals.clear();
                    approvals.add(action.pointId());
                }
                case ADD -> {
                    paths.requirePoint(action.pointId());
                    if (approvals.contains(action.pointId())) return;
                    approvals.add(action.pointId());
                }
                case REMOVE -> {
                    if (!approvals.remove(action.pointId())) return;
                }
                case AUTOMATIC -> throw new IllegalStateException("Automatic binding handled above");
            }
            var replacement = new PathDestinationBinding(DestinationKey.of(target.target()), approvals, target.id());
            draft.setPaths(paths.editBinding(existing, replacement));
        });
    }

    void deleteLink(ServerPlayer editor, MapEditorAction.DeletePathLink action) {
        owner.editorWorlds.requireCurrent(editor);
        owner.mutate(editor, draft -> draft.setPaths(draft.paths().withoutLink(action.linkId())));
    }
}
