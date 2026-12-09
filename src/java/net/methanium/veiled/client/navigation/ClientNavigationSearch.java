package net.methanium.veiled.client.navigation;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.methanium.veiled.client.navigation.ClientNavigationPages.Dependencies;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Outcome;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Submission;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.search.NavigationSearchController;
import net.minecraft.client.Minecraft;

final class ClientNavigationSearch {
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
        if (initial != null) initial.wait.resume(submitted, PerformanceRegistry.shared);
        worker.request(checkpoint -> request.advance(budget, previousGeometry, warm, nextStart, submission.access(), stage, submitted, checkpoint),
            outcome -> {
                scheduled = null;
                if (!current.getAsBoolean()) return;
                if (nextStart != null) initial.rebase = null;
                PerformanceRegistry.shared.recordWall(stage, System.nanoTime() - submitted);
                complete.accept(outcome);
            }, failure -> {
                scheduled = null;
                if (current.getAsBoolean()) failed.accept(failure);
            }, request.retainWork());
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
