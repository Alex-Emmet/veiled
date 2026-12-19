package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.page.LinearMotion;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class AuthoredDestinationPolicyTest {
    private static final PositionRegion REGION = new PositionRegion(8.5, 1, .5, 0, 0, .25);
    private static final DestinationKey DESTINATION = DestinationKey.of(REGION);
    private static final Vec3 ORIGIN = new Vec3(.5, 1, .5);
    private static final CompiledPathNetwork.Point AT_ORIGIN = point(0, ORIGIN);
    private static final CompiledPathNetwork.Point MARKER = point(1, new Vec3(2.5, 1, .5));
    private static final CompiledPathNetwork.Point NEXT = point(2, new Vec3(5.5, 1, .5));
    private static final Vec3 END = new Vec3(8.5, 1, .5);
    private static final BlockPos DOOR = new BlockPos(4, 1, 0);

    @Test
    void aRangePolicyDistinguishesUnavailabilityFromAnAbsentPoint() throws IOException {
        var pages = new HashMap<RoadAssetKey, RoadIndex.Page>();
        var assets = new PagedRoadTestAssets(pages);
        var costs = RoadDestinationCosts.of(assets, DESTINATION, new RoadIndex.Destination(REGION, List.of(), 2, true));

        assertEquals(new RoadDestinationCosts.Lookup.Unknown(), RoadDestinationCosts.NONE.lookup(MARKER.id(), () -> {}));
        var root = new RoadAssetKey.Policy(DESTINATION, 1);
        assertEquals(new RoadDestinationCosts.Lookup.Pending(root), costs.lookup(MARKER.id(), () -> {}));
        pages.put(root, new RoadIndex.Policy(0, List.of(), List.of(new RoadIndex.PolicyRange(MARKER.id(), 0))));
        assertEquals(new RoadDestinationCosts.Lookup.Unreachable(), costs.lookup(AT_ORIGIN.id(), () -> {}));
        var leaf = new RoadAssetKey.Policy(DESTINATION, 0);
        assertEquals(new RoadDestinationCosts.Lookup.Pending(leaf), costs.lookup(MARKER.id(), () -> {}));
        var hint = new RoadIndex.DestinationHint(MARKER.id(), 2, 1, true, null, -1);
        pages.put(leaf, new RoadIndex.Policy(0, List.of(hint)));
        assertEquals(new RoadDestinationCosts.Lookup.Known(hint), costs.lookup(MARKER.id(), () -> {}));
        assertEquals(new RoadDestinationCosts.Lookup.Unreachable(), costs.lookup(NEXT.id(), () -> {}));
        assertEquals(0, assets.activeLeases());
    }

    @Test
    void anEntryJoinKeepsItsProofWhileFollowingTheDestinationPolicy() throws IOException {
        var bound = road(1, MARKER, NEXT, Set.of());
        var join = join(bound);
        var approach = new RoadIndex.Descriptor(2, null, NEXT.id(), null, DESTINATION, REGION, NEXT.position(),
            END, 3, 1, 1, 0, PathPortalDigest.EMPTY);
        var pages = new HashMap<RoadAssetKey, RoadIndex.Page>();
        var assets = new PagedRoadTestAssets(pages);
        var costs = RoadDestinationCosts.of(assets, DESTINATION, new RoadIndex.Destination(REGION, List.of(), 1));
        var exact = List.of(new LocalConnectorSearch.Attachment(AT_ORIGIN, 0));

        try (var policy = new AuthoredDestinationPolicy(assets, DESTINATION, costs, Set.of(),
                AuthoredDestinationPolicy.PREFIX_PIECES)) {
            var policyPage = new RoadAssetKey.Policy(DESTINATION, 0);
            assertEquals(AuthoredDestinationPolicy.Step.MISSING, finish(policy, exact, List.of(join)));
            assertEquals(List.of(policyPage), List.copyOf(policy.awaiting()));

            // The connector already covers the bound road, so only the onward policy step and the first window remain.
            pages.put(policyPage, policy(bound, approach));
            var terminal = new RoadAssetKey.Approach(NEXT.id(), DESTINATION);
            assertEquals(AuthoredDestinationPolicy.Step.MISSING, finish(policy, exact, List.of(join)));
            assertEquals(List.of(terminal, new RoadAssetKey.Geometry(bound.id(), 0)), List.copyOf(policy.awaiting()));

            pages.put(terminal, new RoadIndex.Approach(approach));
            assertEquals(AuthoredDestinationPolicy.Step.FOUND, finish(policy, exact, List.of(join)));
            var selection = policy.takeSelection();
            try (var passages = selection.passages()) {
                assertSame(join.join(), selection.join());
                assertEquals(List.of(new PathPassage.Id(false, bound.id()), new PathPassage.Id(true, approach.id())), ids(passages));
            }
            assertEquals(0, assets.activeLeases());
        }
    }

    @Test
    void equalAttachmentScoresForDifferentInteriorsDeferToFullSearch() throws IOException {
        var otherMarker = point(3, MARKER.position());
        var first = PathPassage.paged(road(1, MARKER, NEXT, Set.of()));
        var second = PathPassage.paged(road(2, otherMarker, NEXT, Set.of()));
        var interiors = List.of(new ForwardRoadQuery.InteriorEntry(NEXT.id(), first, null),
            new ForwardRoadQuery.InteriorEntry(NEXT.id(), second, null));
        var hint = new RoadIndex.DestinationHint(NEXT.id(), 3, 10, true, null, -1);
        var assets = new PagedRoadTestAssets(Map.of());
        var costs = RoadDestinationCosts.of(assets, DESTINATION, new RoadIndex.Destination(REGION, List.of(hint)));
        try (var policy = new AuthoredDestinationPolicy(assets, DESTINATION, costs, Set.of(), 3)) {
            assertEquals(AuthoredDestinationPolicy.Step.INCOMPLETE,
                policy.advance(List.of(), interiors, List.of(), null, new PathWork(1)));
            assertEquals(AuthoredDestinationPolicy.Step.TIED,
                policy.advance(List.of(), interiors, List.of(), null, new PathWork(1)));
        }
    }

    @Test
    void aBlockedPreferredContinuationFallsBackToTheRoadSearch() throws IOException {
        var bound = road(1, MARKER, NEXT, Set.of(DOOR));
        var approach = new RoadIndex.Descriptor(2, null, NEXT.id(), null, DESTINATION, REGION, NEXT.position(),
            END, 3, 1, 1, 0, PathPortalDigest.EMPTY);
        var pages = new HashMap<RoadAssetKey, RoadIndex.Page>(Map.of(
            new RoadAssetKey.Policy(DESTINATION, 0), policy(bound, approach),
            new RoadAssetKey.Outgoing(MARKER.id(), 0), new RoadIndex.Outgoing(List.of(bound), false),
            new RoadAssetKey.Dependencies(bound.id(), 0), new RoadIndex.Dependencies(List.of(DOOR), false)));
        var assets = new PagedRoadTestAssets(pages);
        var costs = RoadDestinationCosts.of(assets, DESTINATION, new RoadIndex.Destination(REGION, List.of(), 1));

        pages.put(new RoadAssetKey.Approach(NEXT.id(), DESTINATION), new RoadIndex.Approach(approach));
        var exact = List.of(new LocalConnectorSearch.Attachment(MARKER, 0));

        for (var locked : List.of(false, true)) {
            try (var policy = new AuthoredDestinationPolicy(assets, DESTINATION, costs, locked ? Set.of(DOOR) : Set.of(),
                    AuthoredDestinationPolicy.PREFIX_PIECES)) {
                var step = finish(policy, exact, List.of());
                assertEquals(locked ? AuthoredDestinationPolicy.Step.SEARCH : AuthoredDestinationPolicy.Step.FOUND, step);
                if (!locked) {
                    var selection = policy.takeSelection();
                    selection.passages().close();
                    assertNull(selection.join());
                }
            }
        }
        assertEquals(0, assets.activeLeases());
    }

    @Test
    void yieldsAValidatedPrefixBeforeFollowingTheWholeRoadSequence() throws IOException {
        var chain = new Chain(8, -1);
        try (var policy = new AuthoredDestinationPolicy(chain.assets, DESTINATION, chain.costs, Set.of(), 3)) {
            assertEquals(AuthoredDestinationPolicy.Step.PREFIX, finish(policy, chain.start(), List.of()));
            var selection = policy.takeSelection();
            try (var passages = selection.passages()) {
                // Only the first three roads were read and checked; the rest of the sequence is untouched.
                assertEquals(chain.ids(0, 3), ids(passages));
                assertEquals(3, chain.outgoingReads());

                assertEquals(AuthoredDestinationPolicy.Step.PREFIX, extend(policy));
                assertEquals(chain.ids(0, 6), ids(passages));
                assertEquals(AuthoredDestinationPolicy.Step.FOUND, extend(policy));
                var complete = new ArrayList<>(chain.ids(0, 8));
                complete.add(new PathPassage.Id(true, chain.approach.id()));
                assertEquals(complete, ids(passages));
                assertEquals(8, chain.outgoingReads());
            }
        }
        assertEquals(0, chain.assets.activeLeases());
    }

    @Test
    void aBlockedContinuationBeyondThePrefixStopsAtTheValidatedBoundary() throws IOException {
        var chain = new Chain(8, 4);
        try (var policy = new AuthoredDestinationPolicy(chain.assets, DESTINATION, chain.costs, Set.of(DOOR), 3)) {
            assertEquals(AuthoredDestinationPolicy.Step.PREFIX, finish(policy, chain.start(), List.of()));
            try (var passages = policy.takeSelection().passages()) {
                assertEquals(chain.ids(0, 3), ids(passages));
                assertEquals(AuthoredDestinationPolicy.Step.SEARCH, extend(policy));
                // The prefix keeps only roads whose access was checked; the blocked road is never appended.
                assertEquals(chain.ids(0, 4), ids(passages));
            }
        }
        assertEquals(0, chain.assets.activeLeases());
    }

    @Test
    void aPartialTailResumesTheSamePolicyFromItsBoundary() throws IOException {
        var chain = new Chain(8, -1);
        try (var policy = new AuthoredDestinationPolicy(chain.assets, DESTINATION, chain.costs, Set.of(), 3);
                var captured = new JourneyPassages(false)) {
            for (int i = 0; i < 5; i++) captured.append(PathPassage.paged(chain.roads.get(i)));
            var tail = RoadTail.capture(DESTINATION, Set.of(), captured, RouteGuarantee.PREFIX_VALIDATED, true);
            AuthoredDestinationPolicy.Step step;
            do step = policy.advance(chain.start(), List.of(), List.of(), tail, new PathWork(1));
            while (step == AuthoredDestinationPolicy.Step.INCOMPLETE);
            assertEquals(AuthoredDestinationPolicy.Step.PREFIX, step);
            try (var selected = policy.takeSelection().passages()) {
                assertEquals(AuthoredDestinationPolicy.Step.PREFIX, extend(policy));
                assertEquals(AuthoredDestinationPolicy.Step.FOUND, extend(policy));
                assertEquals(chain.ids(0, 8).size() + 1, selected.size());
            }
            assertTrue(policy.reusedTail());
            assertEquals(3, chain.outgoingReads());
        }
        assertEquals(0, chain.assets.activeLeases());
    }

    // A straight sequence of one-piece roads to the destination; the road at blockedRoad depends on the door.
    private static final class Chain {
        final List<CompiledPathNetwork.Point> points = new ArrayList<>();
        final List<RoadIndex.Descriptor> roads = new ArrayList<>();
        final RoadIndex.Descriptor approach;
        final PagedRoadTestAssets assets;
        final RoadDestinationCosts costs;

        Chain(int length, int blockedRoad) {
            for (int i = 0; i <= length; i++) points.add(point(10 + i, new Vec3(.5 + i, 1, 4.5)));
            var pages = new HashMap<RoadAssetKey, RoadIndex.Page>();
            var hints = new ArrayList<RoadIndex.DestinationHint>();
            for (int i = 0; i < length; i++) {
                var road = road(10 + i, points.get(i), points.get(i + 1), i == blockedRoad ? Set.of(DOOR) : Set.of());
                roads.add(road);
                pages.put(new RoadAssetKey.Outgoing(points.get(i).id(), 0), new RoadIndex.Outgoing(List.of(road), false));
                if (i == blockedRoad)
                    pages.put(new RoadAssetKey.Dependencies(road.id(), 0), new RoadIndex.Dependencies(List.of(DOOR), false));
                hints.add(new RoadIndex.DestinationHint(points.get(i).id(), length + 1 - i, road.id(), false,
                    points.get(i + 1).id(), 0));
            }
            var last = points.getLast();
            approach = new RoadIndex.Descriptor(100, null, last.id(), null, DESTINATION, REGION, last.position(), END,
                last.position().distanceTo(END), 1, 1,
                0, PathPortalDigest.EMPTY);
            pages.put(new RoadAssetKey.Approach(last.id(), DESTINATION), new RoadIndex.Approach(approach));
            hints.add(new RoadIndex.DestinationHint(last.id(), 1, approach.id(), true, null, -1));
            pages.put(new RoadAssetKey.Policy(DESTINATION, 0), new RoadIndex.Policy(1, hints));
            assets = new PagedRoadTestAssets(pages);
            costs = RoadDestinationCosts.of(assets, DESTINATION, new RoadIndex.Destination(REGION, List.of(), 1));
        }

        List<LocalConnectorSearch.Attachment> start() { return List.of(new LocalConnectorSearch.Attachment(points.getFirst(), 0)); }

        List<PathPassage.Id> ids(int from, int to) {
            return roads.subList(from, to).stream().map(road -> new PathPassage.Id(false, road.id())).toList();
        }

        long outgoingReads() {
            return assets.requests().stream().filter(RoadAssetKey.Outgoing.class::isInstance).distinct().count();
        }
    }

    private static AuthoredDestinationPolicy.Step extend(AuthoredDestinationPolicy policy) throws IOException {
        for (int slice = 0; slice < 100; slice++) {
            var step = policy.extend(new PathWork(1));
            if (step != AuthoredDestinationPolicy.Step.INCOMPLETE) return step;
        }
        throw new AssertionError("Destination policy did not settle");
    }

    private static RoadIndex.Policy policy(RoadIndex.Descriptor bound, RoadIndex.Descriptor approach) {
        var hints = new ArrayList<>(List.of(
            new RoadIndex.DestinationHint(AT_ORIGIN.id(), 20, 3, true, null, -1),
            new RoadIndex.DestinationHint(MARKER.id(), 6, bound.id(), false, NEXT.id(), 0),
            new RoadIndex.DestinationHint(NEXT.id(), 3, approach.id(), true, null, -1)));
        return new RoadIndex.Policy(1, hints);
    }

    private static RoadEntrySearch.Candidate join(RoadIndex.Descriptor bound) {
        var motion = new LinearMotion(PagedNavigationFile.movement(PagedNavigationFile.CORRIDOR_ENVELOPE_FORMAT),
            List.of(MARKER.position()));
        var arc = new NavigationPage.Arc(MARKER.binding(), TraversalType.WALK, 2, List.of(MARKER.position()), List.of(), motion);
        var physical = new GuidedPhysicalArc(new NavigationNode(0, ORIGIN), new NavigationNode(1, MARKER.position()), arc,
            List.of(1));
        var proof = new RoadIndex.EntryJoin(new UUID(4, 1), MARKER.id(), 0, bound.id(), new PhysicalArcRef(AT_ORIGIN.binding(), 0),
            ORIGIN, new Vec3(-1, 1, -1), new Vec3(4, 4, 2));
        var marker = new RoadIndex.Point(MARKER, new RoadIndex.NodeGate(new UUID(3, 1), .5, .5));
        return new RoadEntrySearch.Candidate(new GuidedEntryJoin(new RoadAssetKey.EntryJoin(new UUID(5, 1)), proof, marker, physical),
            bound);
    }

    private static AuthoredDestinationPolicy.Step finish(AuthoredDestinationPolicy policy,
            List<LocalConnectorSearch.Attachment> exact, List<RoadEntrySearch.Candidate> joins) throws IOException {
        for (int slice = 0; slice < 100; slice++) {
            var step = policy.advance(exact, List.of(), joins, null, new PathWork(1));
            if (step != AuthoredDestinationPolicy.Step.INCOMPLETE) return step;
        }
        throw new AssertionError("Destination policy did not settle");
    }

    private static List<PathPassage.Id> ids(JourneyPassages passages) throws IOException {
        var ids = new ArrayList<PathPassage.Id>();
        for (int i = 0; i < passages.size(); i++) ids.add(passages.get(i).id());
        return ids;
    }

    private static RoadIndex.Descriptor road(long id, CompiledPathNetwork.Point from, CompiledPathNetwork.Point to,
            Set<BlockPos> portals) {
        return new RoadIndex.Descriptor(id, new UUID(1, id), from.id(), to.id(), null, null, from.position(), to.position(),
            from.position().distanceTo(to.position()), 1, 1, portals.size(), PathPortalDigest.ofPositions(portals));
    }

    private static CompiledPathNetwork.Point point(int id, Vec3 position) {
        return new CompiledPathNetwork.Point(new UUID(0, id), position,
            new NavigationNodeRef(NavigationPageId.containing(position), id));
    }
}
