package net.methanium.veiled.client.navigation;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.methanium.veiled.client.navigation.ClientNavigationPages.Dependencies;
import net.methanium.veiled.client.navigation.ClientNavigationPages.PathPages;
import net.methanium.veiled.client.navigation.ClientNavigationPages.Ready;
import net.methanium.veiled.client.navigation.ClientRoutePresentation.AcceptedRoute;
import net.methanium.veiled.client.session.SpatialWorkOwner;
import net.methanium.veiled.infrastructure.navigation.path.GuidanceJourney.JourneyWindow;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Outcome;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Submission;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.search.NavigationSearchController;
import net.minecraft.client.Minecraft;

final class ClientNavigationSearch {
    private record TimedOutcome(Outcome outcome, long started, long finished) {}

    static final class Metrics {
        private int slices, roadWaits, physicalWaits, resubmits;
        private long queueNanos, searchNanos, resultWaitNanos, roadWaitNanos, physicalWaitNanos, resubmitNanos;

        void resumed(ClientNavigationWait wait, Dependencies dependencies, long now) {
            var stage = wait.stage();
            if (stage == null) return;
            long elapsed = wait.resume(now, PerformanceRegistry.shared);
            if (stage == PerformanceStage.NAVIGATION_SEARCH_RESUBMIT_WAIT) {
                resubmits++;
                resubmitNanos += elapsed;
            } else if (dependencies instanceof PathPages) {
                roadWaits++;
                roadWaitNanos += elapsed;
                PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_ROAD_DEPENDENCY_WAIT, elapsed);
            } else {
                physicalWaits++;
                physicalWaitNanos += elapsed;
                PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_PHYSICAL_DEPENDENCY_WAIT, elapsed);
            }
        }

        void completed(long submitted, TimedOutcome outcome, long applied) {
            slices++;
            queueNanos += outcome.started() - submitted;
            searchNanos += outcome.finished() - outcome.started();
            long resultWait = applied - outcome.finished();
            resultWaitNanos += resultWait;
            PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_SEARCH_RESULT_WAIT, resultWait);
        }

        NavigationRequestDiagnostics.Timing snapshot() {
            return new NavigationRequestDiagnostics.Timing(slices, queueNanos, searchNanos, resultWaitNanos,
                roadWaits, roadWaitNanos, physicalWaits, physicalWaitNanos, resubmits, resubmitNanos);
        }
    }

    private final NavigationSearchController worker;
    private final ClientNavigationPages pages;
    private Submission scheduled;

    ClientNavigationSearch(Executor executor, ClientNavigationPages pages) {
        this.pages = pages;
        worker = new NavigationSearchController(executor, task -> Minecraft.getInstance().execute(task));
    }

    boolean searching() { return worker.searching(); }
    boolean submitted() { return scheduled != null; }

    void submit(Submission submission, Dependencies needed, boolean warm, BooleanSupplier current,
            Consumer<Outcome> complete, Consumer<Exception> failed) {
        if (!pages.ready(needed)) {
            pages.request(needed);
            return;
        }
        scheduled = submission;
        var request = submission.plan();
        var initial = submission.pending();
        var nextStart = initial == null ? null : initial.rebase;
        var previous = submission.previous();
        var previousGeometry = previous == null ? null : previous.geometry();
        int budget = NavigationGraphReceiver.settings().maxVisitedNodes();
        var stage = warm ? PerformanceStage.NAVIGATION_PHYSICAL_WARMUP
            : request.physical() ? PerformanceStage.NAVIGATION_PHYSICAL_SEARCH_SLICE : PerformanceStage.NAVIGATION_ROAD_SEARCH_SLICE;
        long submitted = System.nanoTime();
        if (initial != null) request.metrics().resumed(initial.wait, needed, submitted);
        worker.request(checkpoint -> {
            long started = System.nanoTime();
            PerformanceRegistry.shared.recordQueueWait(stage, started - submitted);
            var outcome = request.advance(budget, previousGeometry, warm, nextStart, submission.access(), stage, checkpoint);
            return new TimedOutcome(outcome, started, System.nanoTime());
        },
            outcome -> {
                scheduled = null;
                if (!current.getAsBoolean()) return;
                if (nextStart != null) initial.rebase = null;
                long applied = System.nanoTime();
                PerformanceRegistry.shared.recordWall(stage, applied - submitted);
                request.metrics().completed(submitted, outcome, applied);
                complete.accept(outcome.outcome());
            }, failure -> {
                scheduled = null;
                if (current.getAsBoolean()) failed.accept(failure);
            }, request.retainWork());
    }

    void waitFor(JourneyWindow previous, PendingNavigationRequest initial, AcceptedRoute accepted, Dependencies needed) {
        if (previous == null) initial.dependencies = needed;
        else accepted.dependencies = needed;
        pages.request(needed);
    }

    void assetsReady(Minecraft client, NavigationAccessSnapshot access, PendingNavigationRequest initial, AcceptedRoute accepted,
            JourneyWindow current, Predicate<Submission> accepts, Consumer<Submission> schedule) {
        var owner = SpatialWorkOwner.capture(client);
        if (owner == null) return;
        if (initial != null && initial.dependencies != Ready.INSTANCE)
            resumeInitial(client, new Submission(initial.plan, owner, access, null, initial), accepts, schedule);
        if (accepted != null && accepted.producer != null && accepted.dependencies != Ready.INSTANCE
                && current != null && pages.ready(accepted.dependencies)) {
            var submission = new Submission(accepted.producer, owner, access, current, null);
            if (accepts.test(submission)) schedule.accept(submission);
        }
    }

    void resumeInitial(Minecraft client, Submission submission, Predicate<Submission> accepts, Consumer<Submission> schedule) {
        var initial = submission.pending();
        if (submission.initialPoseAvailable(client) && accepts.test(submission) && pages.ready(initial.dependencies))
            schedule.accept(submission);
    }

    boolean pause(PendingNavigationRequest initial) {
        boolean ready = pages.ready(initial.dependencies);
        var stage = ready ? PerformanceStage.NAVIGATION_SEARCH_RESUBMIT_WAIT : PerformanceStage.NAVIGATION_DEPENDENCY_WAIT;
        initial.wait.pause(stage, System.nanoTime());
        return ready;
    }

    void cancel(ClientNavigationPlan request) {
        if (request == null || scheduled == null || request != scheduled.plan()) return;
        worker.cancel();
        scheduled = null;
    }

    CompletableFuture<Void> retire() { return worker.retire(); }
}
