package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.util.UUID;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Direction;
import net.methanium.veiled.map.persistence.AuthoredNavigation.EntryBinding;
import net.methanium.veiled.map.persistence.AuthoredNavigation.EntryRegion;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Position;
import net.methanium.veiled.map.persistence.PathSourceScan;
import net.methanium.veiled.map.persistence.PathSourceRepository.Allowance;
import net.methanium.veiled.map.persistence.PathSourceRepository.Kind;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.minecraft.world.phys.Vec3;

final class RoadEntryJoins {
    private static final Allowance BINDINGS = new Allowance(64, 64 * 1024, 128);
    private static final int DEGREE_LIMIT = 32;

    @FunctionalInterface
    interface Output {
        void add(RoadAssetKey.EntryJoin key, RoadIndex.EntryJoin proof) throws IOException;
    }

    static void compile(View source, ShardedNavigationFile physical, RoadIndex.DirectedCorridor corridor,
            RoadIndex.Descriptor road, long outgoingPage, NavigationNodeRef join, Runnable checkpoint, Output output)
            throws IOException {
        if (corridor.direction() != Direction.FORWARD) return;
        var firstSectionEnd = firstSectionEnd(corridor, road);
        var bindings = new PathSourceScan<>(source.revision(),
            (after, allowance) -> source.entryBindings(corridor.id(), after, allowance), BINDINGS);
        bindings.visitRows(checkpoint, row -> {
            if (!(row instanceof EntryBinding binding) || !binding.corridorId().equals(corridor.id()))
                throw invalid("Entry binding belongs to another corridor");
            if (!permitsStart(binding, corridor, road.fromId(), firstSectionEnd)) return;
            var region = region(source, binding);
            var witness = findWitness(physical, join, region, checkpoint);
            if (witness != null) {
                var origin = physical.node(witness.from(), checkpoint).geometry().position();
                output.add(new RoadAssetKey.EntryJoin(binding.id()), new RoadIndex.EntryJoin(region.id(), road.fromId(),
                    outgoingPage, road.id(), witness, origin, vector(region.min()), vector(region.max())));
            }
        });
    }

    static void validate(View source, ShardedNavigationFile physical, RoadAssetKey.EntryJoin key, RoadIndex.EntryJoin proof,
            RoadIndex.Descriptor road, RoadIndex.DirectedCorridor corridor, NavigationNodeRef join, Runnable checkpoint)
            throws IOException {
        if (!(source.authored(Kind.ENTRY_BINDING, key.binding()).orElse(null) instanceof EntryBinding binding)
                || !permitsStart(binding, corridor, road.fromId(), firstSectionEnd(corridor, road)))
            throw invalid("Entry proof does not authorize the directed road start");
        var region = region(source, binding);
        if (!region.id().equals(proof.region()) || !vector(region.min()).equals(proof.min()) || !vector(region.max()).equals(proof.max())
                || !proof.witness().equals(findWitness(physical, join, region, checkpoint))
                || !physical.node(proof.witness().from(), checkpoint).geometry().position().equals(proof.origin()))
            throw invalid("Entry proof differs from its pinned region or physical witness");
    }

    private static UUID firstSectionEnd(RoadIndex.DirectedCorridor corridor, RoadIndex.Descriptor road) {
        return corridor.waypoints().isEmpty() ? road.toId() : corridor.waypoints().getFirst().id();
    }

    private static boolean permitsStart(EntryBinding binding, RoadIndex.DirectedCorridor corridor, UUID from, UUID after) {
        var first = binding.first();
        var last = binding.last();
        return binding.direction() == Direction.FORWARD && corridor.direction() == Direction.FORWARD
            && binding.corridorId().equals(corridor.id()) && first.fraction() == 0
            && first.before().equals(from) && first.after().equals(after) && last.before().equals(from) && last.after().equals(after);
    }

    private static EntryRegion region(View source, EntryBinding binding) throws IOException {
        if (!(source.authored(Kind.ENTRY_REGION, binding.entryRegionId()).orElse(null) instanceof EntryRegion region))
            throw invalid("Missing pinned entry region");
        return region;
    }

    private static PhysicalArcRef findWitness(ShardedNavigationFile physical, NavigationNodeRef join, EntryRegion region,
            Runnable checkpoint) throws IOException {
        var node = physical.node(join, checkpoint);
        if (node.geometry().kind() != NavigationNodeKind.GROUND || node.incoming() == 0 || node.incoming() > DEGREE_LIMIT)
            return null;
        var key = ShardedNavigationPage.Key.adjacency(join, ShardedNavigationPage.Kind.INCOMING, 0);
        if (!(physical.read(key, checkpoint) instanceof ShardedNavigationPage.Incoming incoming)
                || incoming.entries().size() != node.incoming()) throw invalid("Invalid incoming entry adjacency");
        for (var origin : incoming.entries()) {
            var witness = outgoingWitness(physical, origin, join, region, checkpoint);
            if (witness != null) return witness;
        }
        return null;
    }

    private static PhysicalArcRef outgoingWitness(ShardedNavigationFile physical, NavigationNodeRef origin, NavigationNodeRef join,
            EntryRegion region, Runnable checkpoint) throws IOException {
        var start = physical.node(origin, checkpoint);
        if (origin.equals(join) || start.outgoing() == 0 || start.outgoing() > DEGREE_LIMIT
                || start.geometry().kind() != NavigationNodeKind.GROUND || !contains(region, start.geometry().position())) return null;
        var key = ShardedNavigationPage.Key.adjacency(origin, ShardedNavigationPage.Kind.OUTGOING, 0);
        if (!(physical.read(key, checkpoint) instanceof ShardedNavigationPage.Outgoing outgoing)
                || outgoing.entries().size() != start.outgoing()) throw invalid("Invalid outgoing entry adjacency");
        for (int i = 0; i < outgoing.entries().size(); i++) {
            checkpoint.run();
            var arc = outgoing.entries().get(i);
            if (arc.target().equals(join) && arc.traversal() == TraversalType.WALK && arc.motion() != null
                    && arc.motion().profile() == NavigationMovementProfile.V6
                    && arc.motion().ends().stream().allMatch(end -> contains(region, end))) {
                var witness = new PhysicalArcRef(origin, i);
                physical.arc(witness, checkpoint);
                return witness;
            }
        }
        return null;
    }

    private static boolean contains(EntryRegion region, Vec3 point) {
        return RoadIndex.EntryJoin.contains(vector(region.min()), vector(region.max()), point);
    }

    private static Vec3 vector(Position position) { return new Vec3(position.x(), position.y(), position.z()); }
    private static IOException invalid(String message) { return new InvalidNavigationArtifactException(message); }

    private RoadEntryJoins() {}
}
