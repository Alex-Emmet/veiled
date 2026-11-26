package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.IOException;
import java.nio.channels.FileChannel;
import net.methanium.veiled.infrastructure.navigation.compilation.PathNetworkCompiler.RouteInput;
import net.methanium.veiled.infrastructure.navigation.compilation.PhysicalRouteSearchState.Label;
import net.methanium.veiled.infrastructure.navigation.compilation.PhysicalRouteSearchState.Pending;
import net.methanium.veiled.infrastructure.navigation.compilation.PhysicalRouteSearchState.Relaxation;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.map.navigation.PathLink;

final class PathConnectionCompiler {
    private final RouteInput routes;

    PathConnectionCompiler(RouteInput routes) {
        this.routes = routes;
    }

    boolean compile(PathLink link, Point from, Point to, PathNetworkCompiler.Output output) throws IOException {
        try (var state = PhysicalRouteSearchState.open(routes.pages(), routes.scratch())) {
            state.set(from.binding(), new Label(0, null, 0));
            state.offer(new Pending(from.binding(), 0, from.position().distanceTo(to.position())));
            Pending current;
            while ((current = state.pollCurrent(Double.POSITIVE_INFINITY, routes.checkpoint())) != null) {
                if (current.ref().equals(to.binding())) {
                    output.routedConnection(link.id(), from, to, routes.steps(sink -> replay(from, to, state, sink)));
                    return true;
                }

                var settled = current;
                routes.pages().visitOutgoing(settled.ref(), (ordinal, arc) -> {
                    routes.checkpoint().run();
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

    void compile(PathLink link, Point from, Point to, PathNetworkCompiler.Output output,
            NavigationCompileSteps<?> work, NavigationCompileSteps.Result<Boolean> done) throws IOException {
        new LinkSearch(link, from, to, output, work, done).poll();
    }

    private final class LinkSearch {
        private final PathLink link;
        private final Point from, to;
        private final PathNetworkCompiler.Output output;
        private final NavigationCompileSteps<?> work;
        private final NavigationCompileSteps.Result<Boolean> done;
        private final PhysicalRouteSearchState state;
        private Pending current;
        private long ordinal;
        private FileChannel reverse;
        private NavigationNodeRef cursor;
        private long remaining;

        LinkSearch(PathLink link, Point from, Point to, PathNetworkCompiler.Output output,
                NavigationCompileSteps<?> work, NavigationCompileSteps.Result<Boolean> done) throws IOException {
            this.link = link;
            this.from = from;
            this.to = to;
            this.output = output;
            this.work = work;
            this.done = done;
            state = work.own(PhysicalRouteSearchState.open(routes.pages(), routes.scratch()));
            state.set(from.binding(), new Label(0, null, 0));
            state.offer(new Pending(from.binding(), 0, from.position().distanceTo(to.position())));
        }

        private void poll() {
            state.next(work, routes.checkpoint(), this::settle, () -> finish(false));
        }

        private void settle(Pending settled) throws IOException {
            if (settled.ref().equals(to.binding())) beginReplay();
            else {
                current = settled;
                ordinal = 0;
                readPage();
            }
        }

        private void readPage() throws IOException {
            var page = routes.pages().outgoing(current.ref(), ordinal);
            if (page.entries().isEmpty()) {
                poll();
                return;
            }
            state.relaxPage(work, current, ordinal, page.entries(), routes.checkpoint(), (arc, cost, first) -> {
                double estimate = arc.passage().getLast().distanceTo(to.position());
                return new Relaxation(new Pending(arc.target(), cost, cost + estimate), new Label(cost, current.ref(), first));
            }, () -> {
                ordinal = page.next();
                if (page.exhausted()) poll();
                else work.io(this::readPage);
            });
        }

        private void beginReplay() throws IOException {
            if (!(output instanceof PathNetworkCompiler.WitnessOutput witnesses)) {
                output.routedConnection(link.id(), from, to, routes.steps(sink -> replay(from, to, state, sink)));
                finish(true);
                return;
            }

            witnesses.beginConnection(link.id(), from, to);
            reverse = work.own(PhysicalRouteSearchState.temporary(routes.scratch()));
            cursor = to.binding();
            work.io(() -> reverse(witnesses));
        }

        private void reverse(PathNetworkCompiler.WitnessOutput witnesses) throws IOException {
            for (int index = 0; index < PhysicalRouteSearchState.BATCH && !cursor.equals(from.binding()); index++) {
                var label = state.label(cursor);
                if (label == null || label.adjacent() == null) throw new IOException("Missing physical route predecessor");
                state.spool(reverse, remaining++, label.adjacent(), label.ordinal());
                cursor = label.adjacent();
            }
            if (cursor.equals(from.binding())) work.io(() -> emit(witnesses));
            else work.io(() -> reverse(witnesses));
        }

        private void emit(PathNetworkCompiler.WitnessOutput witnesses) throws IOException {
            for (int index = 0; index < PhysicalRouteSearchState.BATCH && remaining > 0; index++) {
                witnesses.accept(state.replay(reverse, --remaining));
            }
            if (remaining > 0) work.io(() -> emit(witnesses));
            else {
                witnesses.endRoute();
                work.close(reverse);
                finish(true);
            }
        }

        private void finish(boolean reached) throws IOException {
            work.close(state);
            done.accept(reached);
        }
    }

    private void replay(Point from, Point to, PhysicalRouteSearchState state, PathNetworkCompiler.WitnessSink sink)
            throws IOException {
        try (var reverse = PhysicalRouteSearchState.temporary(routes.scratch())) {
            long count = 0;
            var cursor = to.binding();
            while (!cursor.equals(from.binding())) {
                routes.checkpoint().run();
                var label = state.label(cursor);
                if (label == null || label.adjacent() == null) throw new IOException("Missing physical route predecessor");
                state.spool(reverse, count++, label.adjacent(), label.ordinal());
                cursor = label.adjacent();
            }
            while (count > 0) {
                routes.checkpoint().run();
                var step = state.replay(reverse, --count);
                sink.accept(step);
            }
        }
    }
}
