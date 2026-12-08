package net.methanium.veiled.infrastructure.navigation.graph;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.minecraft.core.BlockPos;

/** Published standard-player movement geometry. Adjacency and portal IDs are revision-local. */
public final class NavigationGraph {
    public static final String STANDARD_PLAYER = MapCompatibility.LEGACY_MOVEMENT_PROFILE;

    private final long revision;
    private final String movementProfile;
    private final List<NavigationNode> nodes;
    private final List<List<NavigationEdge>> adjacency;
    private final List<BlockPos> portals;

    public NavigationGraph(long revision, String movementProfile, List<NavigationNode> nodes,
            List<List<NavigationEdge>> adjacency, List<BlockPos> portals) {
        this(revision, movementProfile, nodes, adjacency, portals, () -> {});
    }

    public NavigationGraph(long revision, String movementProfile, List<NavigationNode> nodes,
            List<List<NavigationEdge>> adjacency, List<BlockPos> portals, Runnable checkpoint) {
        this.revision = revision;
        this.movementProfile = movementProfile;
        this.nodes = List.copyOf(nodes);
        var rows = new ArrayList<List<NavigationEdge>>(adjacency.size());
        for (int i = 0; i < adjacency.size(); i++) {
            NavigationGraphValidator.checkInterrupted(i, checkpoint);
            rows.add(List.copyOf(adjacency.get(i)));
        }
        this.adjacency = List.copyOf(rows);

        var positions = new ArrayList<BlockPos>(portals.size());
        for (int i = 0; i < portals.size(); i++) {
            NavigationGraphValidator.checkInterrupted(i, checkpoint);
            positions.add(portals.get(i).immutable());
        }
        this.portals = List.copyOf(positions);
        NavigationGraphValidator.validate(revision, movementProfile, this.nodes, this.adjacency, this.portals, checkpoint);
    }

    public long revision() { return revision; }
    public String movementProfile() { return movementProfile; }
    public List<NavigationNode> nodes() { return nodes; }
    public List<List<NavigationEdge>> adjacency() { return adjacency; }
    public List<BlockPos> portals() { return portals; }

    @Override
    public boolean equals(Object other) {
        return other instanceof NavigationGraph that && revision == that.revision
            && movementProfile.equals(that.movementProfile) && nodes.equals(that.nodes)
            && adjacency.equals(that.adjacency) && portals.equals(that.portals);
    }

    @Override
    public int hashCode() {
        return Objects.hash(revision, movementProfile, nodes, adjacency, portals);
    }
}
