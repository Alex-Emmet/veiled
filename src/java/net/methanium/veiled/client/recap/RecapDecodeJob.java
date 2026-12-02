package net.methanium.veiled.client.recap;

import java.util.Map;
import java.util.function.BiConsumer;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.client.diagnostics.WorkOutcome;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.debug.client.DiagnosticStage;
import net.methanium.veiled.network.recap.RecapCodec;
import net.methanium.veiled.presentation.recap.model.MatchRecap;
import net.methanium.veiled.presentation.recap.model.RecapKey;

final class RecapDecodeJob implements Runnable {
    record Result(MatchRecap recap, RecapHistoryIndex index) {}

    private final RecapKey key;
    private final long revision;
    private final long charge;
    private final ClientDiagnostics.WorkToken work;
    private final BiConsumer<Result, RuntimeException> completion;
    private RecapTransfer.Sealed input;

    RecapDecodeJob(RecapKey key, long revision, long charge, RecapTransfer.Sealed input,
            BiConsumer<Result, RuntimeException> completion) {
        this.key = key;
        this.revision = revision;
        this.charge = charge;
        this.input = input;
        this.completion = completion;
        work = ClientDiagnostics.beginWork();
    }

    void cancel() {
        ClientDiagnostics.completeWork(DiagnosticStage.RECAP_DECODE, work, 0, WorkOutcome.CANCELLED, null, null);
    }

    void releaseInput() {
        input = null;
        ClientMatchRecapStore.releaseDecodeBytes(charge);
    }

    @Override
    public void run() {
        long started = System.nanoTime();
        long assembled = started;
        int bytes = 0;
        Result result = null;
        RuntimeException failure = null;
        try {
            byte[] data = input.assemble();
            assembled = System.nanoTime();
            bytes = data.length;
            var recap = RecapCodec.decode(data);
            if (!recap.matchId().equals(key.matchId()) || recap.revision() != revision) {
                throw new IllegalArgumentException("Recap identity mismatch");
            }
            result = new Result(recap, new RecapHistoryIndex(recap));
        } catch (RuntimeException invalid) {
            failure = invalid;
            if (bytes == 0) assembled = System.nanoTime();
        } finally {
            releaseInput();
        }

        ClientDiagnostics.completeWork(DiagnosticStage.RECAP_DECODE, work, bytes,
            failure == null ? WorkOutcome.COMPLETED : WorkOutcome.FAILED,
            failure == null ? null : DiagnosticFailurePoint.RECAP_DECODE, failure, Map.of(),
            Map.of("queue_wait_nanos", ClientDiagnostics.queueWaitNanos(work, started),
                "assembly_nanos", assembled - started, "execution_nanos", System.nanoTime() - assembled));
        completion.accept(result, failure);
    }
}
