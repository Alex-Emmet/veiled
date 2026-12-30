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
            case MapEditorAction.DepartPathDestination depart -> {
                var hub = PathPointPlacement.hub(depart.hubId(), destination(draft, depart.destinationId()).target());
                if (draft.paths().points().stream().noneMatch(point -> PathPointPlacement.samePosition(point, hub)))
                    requirePlacement(editor, draft, hub);
            }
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

    void depart(ServerPlayer editor, MapEditorAction.DepartPathDestination action) {
        owner.editorWorlds.requireCurrent(editor);
        owner.mutate(editor, draft -> {
            var target = destination(draft, action.destinationId());
            var paths = draft.paths();
            paths.requirePoint(action.toId());
            var created = PathPointPlacement.hub(action.hubId(), target.target());
            var hub = paths.points().stream().filter(point -> PathPointPlacement.samePosition(point, created)).findFirst().orElse(null);
            if (hub == null) {
                requirePlacement(editor, draft, created);
                hub = created;
                paths = paths.addPoint(hub);
            }
            if (hub.id().equals(action.toId())) throw VeiledOperationException.translated("error.veiled.map.path_link_direction");

            var link = new PathLink(action.linkId(), hub.id(), action.toId(), action.direction());
            boolean linked = false;
            for (var existing : paths.links()) {
                if (existing.touches(link.fromId()) && existing.touches(link.toId())) {
                    if (existing.direction() != link.direction() || !existing.fromId().equals(link.fromId()))
                        throw VeiledOperationException.translated("error.veiled.map.path_link_direction");
                    linked = true;
                }
            }
            if (!linked) paths = paths.addLink(link);

            // Explicit destinations must approve the marker point so routes to them still end there.
            var binding = paths.destinationBindings().stream()
                .filter(value -> target.id().equals(value.objectId())).findFirst().orElse(null);
            if (binding != null && !binding.pointIds().contains(hub.id())) {
                var approvals = new ArrayList<>(binding.pointIds());
                approvals.add(hub.id());
                paths = paths.editBinding(binding, new PathDestinationBinding(binding.destination(), approvals, target.id()));
            }
            if (!paths.equals(draft.paths())) draft.setPaths(paths);
        });
    }

    private static net.methanium.veiled.map.persistence.PathSourceRepository.Destination destination(MapDraft draft, UUID id) {
        return LegacySourceReader.destinations(draft.build(0)).stream().filter(value -> value.id().equals(id)).findFirst()
            .orElseThrow(() -> VeiledOperationException.translated("error.veiled.map.path_binding_destination"));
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

    void setPreference(ServerPlayer editor, MapEditorAction.SetPathLinkPreference action) {
        owner.editorWorlds.requireCurrent(editor);
        owner.mutate(editor, draft -> {
            var paths = draft.paths().withPreference(action.linkId(), action.preference());
            if (!paths.equals(draft.paths())) draft.setPaths(paths);
        });
    }

    void deleteLink(ServerPlayer editor, MapEditorAction.DeletePathLink action) {
        owner.editorWorlds.requireCurrent(editor);
        owner.mutate(editor, draft -> draft.setPaths(draft.paths().withoutLink(action.linkId())));
    }
}
