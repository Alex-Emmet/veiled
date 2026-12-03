package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.IOException;
import java.nio.channels.FileChannel;
import net.methanium.veiled.infrastructure.navigation.compilation.PathNetworkCompiler.RouteInput;
import net.methanium.veiled.infrastructure.navigation.compilation.PhysicalRouteSearchState.Label;
import net.methanium.veiled.infrastructure.navigation.compilation.PhysicalRouteSearchState.Pending;
import net.methanium.veiled.infrastructure.navigation.compilation.PhysicalRouteSearchState.Relaxation;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex;
import net.methanium.veiled.map.navigation.PathLink;
import net.minecraft.world.phys.Vec3;

final class PathConnectionCompiler {
    interface AuthoredOutput {
        void begin(NavigationNodeRef reached) throws IOException;
        void accept(PhysicalArcRef arc, LinearAuthoredCorridor.Proof proof) throws IOException;
        void end() throws IOException;
    }

    private record LegacyConnection(PathLink link, Point to, PathNetworkCompiler.Output output, boolean stream) {}

    private final RouteInput routes;

    PathConnectionCompiler(RouteInput routes) {
        this.routes = routes;
    }

    boolean compile(PathLink link, Point from, Point to, PathNetworkCompiler.Output output) throws IOException {
        var work = new NavigationCompileSteps<Boolean>(Runnable::run, Runnable::run, routes.checkpoint());
        work.io(() -> new LinkSearch(from, new LegacyConnection(link, to, output, false), null, null, work, work::complete).poll());
        return work.synchronousResult();
    }

    void compile(PathLink link, Point from, Point to, PathNetworkCompiler.Output output,
            NavigationCompileSteps<?> work, NavigationCompileSteps.Result<Boolean> done) throws IOException {
        new LinkSearch(from, new LegacyConnection(link, to, output, true), null, null, work, done).poll();
    }

    boolean compileAuthored(Point from, LinearAuthoredCorridor.Request request, AuthoredOutput output) throws IOException {
        var work = new NavigationCompileSteps<Boolean>(Runnable::run, Runnable::run, routes.checkpoint());
        work.io(() -> compileAuthored(from, request, output, work, work::complete));
        return work.synchronousResult();
    }

    void compileAuthored(Point from, LinearAuthoredCorridor.Request request, AuthoredOutput output,
            NavigationCompileSteps<?> work, NavigationCompileSteps.Result<Boolean> done) throws IOException {
        if (!request.startsAt(routes.pages().node(from.binding()))) {
            done.accept(false);
            return;
        }

        new LinkSearch(from, null, request, output, work, done).poll();
    }

    private final class LinkSearch {
        private final Point from;
        private final LegacyConnection legacy;
        private final LinearAuthoredCorridor.Request request;
        private final AuthoredOutput output;
        private final NavigationCompileSteps<?> work;
        private final NavigationCompileSteps.Result<Boolean> done;
        private final PhysicalRouteSearchState state;
        private final NavigationScratchIndex product;
        private Pending current;
        private long ordinal;
        private FileChannel reverse;
        private NavigationNodeRef cursor;
        private int cursorSection;
        private long remaining;

        LinkSearch(Point from, LegacyConnection legacy, LinearAuthoredCorridor.Request request, AuthoredOutput output,
                NavigationCompileSteps<?> work, NavigationCompileSteps.Result<Boolean> done) throws IOException {
            this.from = from;
            this.legacy = legacy;
            this.request = request;
            this.output = output;
            this.work = work;
            this.done = done;
            product = request != null && request.corridor().finalSection() > 0
                ? work.own(new NavigationScratchIndex(routes.scratch())) : null;
            state = work.own(PhysicalRouteSearchState.open(routes.pages(), routes.scratch(), product));
            state.set(from.binding(), new Label(0, null, 0));
            double priority = legacy == null ? 0 : from.position().distanceTo(legacy.to().position());
            state.offer(new Pending(from.binding(), 0, priority));
        }

        private void poll() {
            state.next(work, routes.checkpoint(), this::settle, () -> finish(false));
        }

        private void settle(Pending settled) throws IOException {
            var ref = settled.ref();
            boolean reached = request == null ? ref.equals(legacy.to().binding())
                : settled.section() == request.corridor().finalSection() && request.goal().accepts(ref, routes.pages().node(ref));
            if (reached) {
                beginReplay(ref, settled.section());
            } else {
                current = settled;
                ordinal = 0;
                readPage();
            }
        }

        private void readPage() throws IOException {
            var settled = current;
            var page = routes.pages().outgoing(settled.ref(), ordinal);
            if (page.entries().isEmpty()) {
                poll();
                return;
            }

            var corridor = request == null ? null : request.corridor();
            Vec3 start = null;
            if (corridor != null) {
                var physical = routes.pages().node(settled.ref());
                start = physical.position();
                for (var arc : page.entries()) {
                    routes.checkpoint().run();
                    if (arc.motion() != null) arc.validateEndpoints(physical, routes.pages().node(arc.target()));
                }
            }

            var foot = start;
            var target = legacy == null ? null : legacy.to().position();
            state.relaxPage(work, settled, ordinal, page.entries(), routes.checkpoint(), (arc, cost, first, sink) -> {
                if (corridor == null) {
                    double priority = cost + arc.passage().getLast().distanceTo(target);
                    sink.accept(new Relaxation(new Pending(arc.target(), cost, priority), new Label(cost, settled.ref(), first)));
                } else if (Double.isFinite(cost)) {
                    for (var transition : corridor.transitions(foot, arc, settled.section())) {
                        sink.accept(new Relaxation(new Pending(arc.target(), cost, cost, transition.section()),
                            new Label(cost, settled.ref(), first, settled.section(), transition.trace())));
                    }
                }
            }, () -> {
                ordinal = page.next();
                if (page.exhausted()) poll();
                else work.io(this::readPage);
            });
        }

        private void beginReplay(NavigationNodeRef reached, int section) throws IOException {
            if (legacy == null) {
                output.begin(reached);
            } else if (legacy.stream() && legacy.output() instanceof PathNetworkCompiler.WitnessOutput witnesses) {
                witnesses.beginConnection(legacy.link().id(), from, legacy.to());
            } else {
                legacy.output().routedConnection(legacy.link().id(), from, legacy.to(), routes.steps(steps -> replay(reached, steps)));
                finish(true);
                return;
            }

            reverse = work.own(PhysicalRouteSearchState.temporary(routes.scratch()));
            cursor = reached;
            cursorSection = section;
            work.io(this::reverse);
        }

        private void reverse() throws IOException {
            for (int index = 0; index < PhysicalRouteSearchState.BATCH && !atStart(); index++) {
                if (request == null) {
                    cursor = spool(reverse, cursor, remaining++);
                } else {
                    var label = state.label(cursor, cursorSection);
                    if (label == null || label.adjacent() == null) throw new IOException("Missing authored route predecessor");
                    state.spoolAuthored(reverse, remaining++, label, cursorSection);
                    cursor = label.adjacent();
                    cursorSection = label.adjacentSection();
                }
            }
            if (atStart()) work.io(this::emit);
            else work.io(this::reverse);
        }

        private boolean atStart() {
            return cursorSection == 0 && cursor.equals(from.binding());
        }

        private void emit() throws IOException {
            for (int index = 0; index < PhysicalRouteSearchState.BATCH && remaining > 0; index++) {
                if (request != null) {
                    var step = state.replayAuthored(reverse, --remaining);
                    output.accept(step.arc(), request.corridor().proof(step.fromSection(), step.toSection(), step.trace()));
                } else {
                    ((PathNetworkCompiler.WitnessOutput) legacy.output()).accept(state.replay(reverse, --remaining));
                }
            }
            if (remaining > 0) work.io(this::emit);
            else {
                if (legacy == null) output.end();
                else ((PathNetworkCompiler.WitnessOutput) legacy.output()).endRoute();
                work.close(reverse);
                finish(true);
            }
        }

        private void finish(boolean reached) throws IOException {
            work.close(state);
            if (product != null) work.close(product);
            done.accept(reached);
        }

        private void replay(NavigationNodeRef reached, PathNetworkCompiler.WitnessSink sink) throws IOException {
            try (var spool = PhysicalRouteSearchState.temporary(routes.scratch())) {
                long count = 0;
                var ref = reached;
                while (!ref.equals(from.binding())) {
                    routes.checkpoint().run();
                    ref = spool(spool, ref, count++);
                }
                while (count > 0) {
                    routes.checkpoint().run();
                    sink.accept(state.replay(spool, --count));
                }
            }
        }

        private NavigationNodeRef spool(FileChannel spool, NavigationNodeRef ref, long index) throws IOException {
            var label = state.label(ref);
            if (label == null || label.adjacent() == null) throw new IOException("Missing physical route predecessor");
            state.spool(spool, index, label.adjacent(), label.ordinal());
            return label.adjacent();
        }
    }
}
