package net.methanium.veiled.client.diagnostics;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import net.methanium.veiled.client.atmosphere.RendererPreferencesStore;
import net.methanium.veiled.client.hosting.PrivateHosting;
import net.methanium.veiled.client.onboarding.ClientOnboarding;
import net.methanium.veiled.client.recap.ClientMatchRecapStore;
import net.methanium.veiled.telemetry.OwnerQuiescenceOutcome;
import net.methanium.veiled.telemetry.TelemetryHub;

public final class ClientTelemetryShutdown {
    private enum Phase { ADMISSION, PRODUCERS, WINDOWS, EVIDENCE, COORDINATION }
    private static final AtomicInteger failed = new AtomicInteger();
    private static CompletableFuture<Void> producers;

    private ClientTelemetryShutdown() { }

    public static void stop() {
        try {
            var attempt = TelemetryHub.requestClose();
            if (!attempt.tryBeginOwnerQuiescence()) return;
            try {
                boolean complete = phase(Phase.ADMISSION, () -> {
                    ClientDiagnostics.beginProducerShutdown();
                    return true;
                });
                complete &= phase(Phase.PRODUCERS, () -> attempt.await(quiesce()));
                complete &= phase(Phase.WINDOWS, ClientDiagnostics::flushFinalWindows);
                complete &= phase(Phase.EVIDENCE, () -> ClientDiagnostics.closeEvidenceQueue(attempt));
                attempt.completeOwnerQuiescence(complete ? OwnerQuiescenceOutcome.COMPLETED : OwnerQuiescenceOutcome.INCOMPLETE);
            } finally { TelemetryHub.finishClose(attempt); }
        } catch (RuntimeException | LinkageError failure) {
            failed.getAndUpdate(value -> value | 1 << Phase.COORDINATION.ordinal());
        } finally {
            quiesce();
        }
    }

    private static boolean phase(Phase phase, Supplier<Boolean> work) {
        try {
            if (work.get()) return true;
        } catch (RuntimeException | LinkageError failure) { }
        failed.getAndUpdate(value -> value | 1 << phase.ordinal());
        return false;
    }

    private static CompletableFuture<Void> quiesce() {
        if (producers != null) return producers;
        var result = new CompletableFuture<Void>();
        producers = result;
        var cleanup = List.<Supplier<CompletableFuture<Void>>>of(PrivateHosting::quiesce, ClientMatchRecapStore::quiesce,
            ClientOnboarding::quiesce, RendererPreferencesStore::quiesce).stream().map(ClientTelemetryShutdown::startCleanup).toArray(CompletableFuture[]::new);
        CompletableFuture.allOf(cleanup).whenComplete((ignored, failure) -> {
            if (failure == null) result.complete(null);
            else result.completeExceptionally(failure);
        });
        return result;
    }

    private static CompletableFuture<Void> startCleanup(Supplier<CompletableFuture<Void>> owner) {
        try { return java.util.Objects.requireNonNull(owner.get()); }
        catch (RuntimeException | LinkageError failure) { return CompletableFuture.failedFuture(failure); }
    }
}
