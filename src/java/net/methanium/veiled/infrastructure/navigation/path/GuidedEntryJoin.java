package net.methanium.veiled.infrastructure.navigation.path;

import java.util.ArrayList;
import java.util.Collections;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.minecraft.world.phys.Vec3;

record GuidedEntryJoin(RoadAssetKey.EntryJoin key, RoadIndex.EntryJoin proof, RoadIndex.Point marker, GuidedPhysicalArc physical) {
    GuidedEntryJoin {
        var arc = physical.geometry();
        if (marker.gate() == null || !marker.point().id().equals(proof.point())
                || !marker.point().binding().equals(arc.target())
                || !marker.point().position().equals(physical.target().position())
                || !physical.source().position().equals(proof.origin())
                || physical.source().kind() != NavigationNodeKind.GROUND || physical.target().kind() != NavigationNodeKind.GROUND
                || arc.traversal() != TraversalType.WALK || !proof.contains(proof.origin())
                || !arc.motion().ends().stream().allMatch(proof::contains))
            throw new IllegalArgumentException("Invalid guided entry connector");
    }

    LocalConnectorSearch.Attachment attachment() {
        return new LocalConnectorSearch.Attachment(marker.point(), physical.geometry().cost());
    }

    NavigationRoute route() {
        var passage = physical.geometry().passage();
        var points = new ArrayList<Vec3>(passage.size() + 1);
        points.add(proof.origin());
        points.addAll(passage);
        return new NavigationRoute(points, Collections.nCopies(passage.size(), TraversalType.WALK));
    }
}
