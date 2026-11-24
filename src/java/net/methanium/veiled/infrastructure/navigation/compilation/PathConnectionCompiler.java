package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.IOException;
import java.nio.file.Path;
import net.methanium.veiled.infrastructure.navigation.compilation.PhysicalRouteSearchState.Label;
import net.methanium.veiled.infrastructure.navigation.compilation.PhysicalRouteSearchState.Pending;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.map.navigation.PathLink;

final class PathConnectionCompiler {
    private final CompilationNavigationPages pages;
    private final Path scratch;
    private final Runnable checkpoint;

    PathConnectionCompiler(CompilationNavigationPages pages, Path scratch, Runnable checkpoint) {
        this.pages = pages;
        this.scratch = scratch;
        this.checkpoint = checkpoint;
    }

    boolean compile(PathLink link, Point from, Point to, PathNetworkCompiler.Output output) throws IOException {
        try (var state = PhysicalRouteSearchState.open(pages, scratch)) {
            state.set(from.binding(), new Label(0, null, 0));
            state.offer(new Pending(from.binding(), 0, from.position().distanceTo(to.position())));
            Pending current;
            while ((current = state.poll()) != null) {
                checkpoint.run();
                if (current.cost() != state.label(current.ref()).cost()) continue;
                if (current.ref().equals(to.binding())) {
                    output.routedConnection(link.id(), from, to, sink -> replay(from, to, state, sink));
                    return true;
                }

                var settled = current;
                pages.visitOutgoing(settled.ref(), (ordinal, arc) -> {
                    checkpoint.run();
                    double cost = settled.cost() + arc.cost();
                    var previous = state.label(arc.target());
                    if (previous != null && previous.cost() <= cost) return;

                    double estimate = arc.passage().getLast().distanceTo(to.position());
                    state.set(arc.target(), new Label(cost, settled.ref(), ordinal));
                    state.offer(new Pending(arc.target(), cost, cost + estimate));
                });
            }
            return false;
        }
    }

    private void replay(Point from, Point to, PhysicalRouteSearchState state, PathNetworkCompiler.RouteSink sink)
            throws IOException {
        try (var reverse = PhysicalRouteSearchState.temporary(scratch)) {
            long count = 0;
            var cursor = to.binding();
            while (!cursor.equals(from.binding())) {
                checkpoint.run();
                var label = state.label(cursor);
                if (label == null || label.adjacent() == null) throw new IOException("Missing physical route predecessor");
                state.spool(reverse, count++, label.adjacent(), label.ordinal());
                cursor = label.adjacent();
            }
            while (count > 0) {
                checkpoint.run();
                var step = state.replay(reverse, --count);
                pages.emit(step.from(), step.outgoingOrdinal(), sink);
            }
        }
    }
}
