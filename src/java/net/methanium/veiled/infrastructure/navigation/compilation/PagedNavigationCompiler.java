package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Stream;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationMovementProfile;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.map.spatial.SpatialDestinations;
import net.minecraft.core.SectionPos;

public final class PagedNavigationCompiler {
    static final Comparator<NavigationNode> NODE_ORDER =
        Comparator.comparingDouble((NavigationNode node) -> node.position().x)
            .thenComparingDouble(node -> node.position().z)
            .thenComparingDouble(node -> node.position().y)
            .thenComparing(NavigationNode::kind);

    private PagedNavigationCompiler() {}

    public static void compile(CapturedMapGeometry geometry, Path target, Runnable checkpoint) throws IOException {
        try (var scope = PerformanceTimer.start(PerformanceStage.NAVIGATION_COMPILE)) {
            var anchors = new NavigationSamplingAnchors(geometry.definition());
            Iterable<NavigationPage> pages = () -> orderedSections(geometry).flatMap(section -> {
                checkpoint.run();
                var window = new NavigationCompileWindow(section);
                var graph = NavigationGraphCompiler.compile(geometry, window, anchors, NavigationMovementProfile.V5, checkpoint).graph();
                return pages(graph, window, checkpoint).stream();
            }).iterator();
            PagedNavigationFile.write(target, geometry.definition().artifactRevision(), pages,
                SpatialDestinations.required(geometry.definition()), checkpoint);
        }
    }

    static Stream<SectionPos> orderedSections(CapturedMapGeometry geometry) {
        return geometry.sections().keySet().stream().map(SectionPos::of)
            .sorted(Comparator.comparingInt(SectionPos::minBlockX).thenComparingInt(SectionPos::minBlockZ)
                .thenComparingInt(SectionPos::minBlockY));
    }

    private static List<NavigationPage> pages(NavigationGraph graph, NavigationCompileWindow window, Runnable checkpoint) {
        var byPage = new TreeMap<NavigationPageId, List<NavigationNode>>();
        for (var node : graph.nodes()) {
            var id = NavigationPageId.containing(node.position());
            byPage.computeIfAbsent(id, ignored -> new ArrayList<>()).add(node);
        }

        var refs = new NavigationNodeRef[graph.nodes().size()];
        var builders = new PageNode[graph.nodes().size()];
        for (var entry : byPage.entrySet()) {
            var nodes = entry.getValue();
            nodes.sort(NODE_ORDER);
            for (int i = 0; i < nodes.size(); i++) {
                var node = nodes.get(i);
                refs[node.id()] = new NavigationNodeRef(entry.getKey(), i);
                if (window.owns(node.position())) builders[node.id()] = new PageNode(new NavigationNode(i, node.position(), node.kind()));
            }
        }

        for (var node : graph.nodes()) {
            checkpoint.run();
            for (var edge : graph.adjacency().get(node.id())) {
                var start = builders[edge.from()];
                var end = builders[edge.to()];
                if (start != null) {
                    var portals = edge.portals().stream().map(graph.portals()::get).toList();
                    start.outgoing.add(new NavigationPage.Arc(refs[edge.to()], edge.traversal(), edge.cost(), edge.passage(), portals));
                }
                if (end != null) end.incoming.add(refs[edge.from()]);
            }
        }

        var result = new ArrayList<NavigationPage>();
        for (var entry : byPage.entrySet()) {
            var nodes = entry.getValue();
            if (!window.owns(nodes.getFirst().position())) continue;
            var page = nodes.stream().map(node -> builders[node.id()].finish()).toList();
            result.add(new NavigationPage(entry.getKey(), page));
        }
        return result;
    }

    private static final class PageNode {
        final NavigationNode geometry;
        final List<NavigationPage.Arc> outgoing = new ArrayList<>();
        final List<NavigationNodeRef> incoming = new ArrayList<>();

        PageNode(NavigationNode geometry) { this.geometry = geometry; }
        NavigationPage.Node finish() { return new NavigationPage.Node(geometry, outgoing, incoming); }
    }
}
