package net.methanium.veiled.client.diagnostics;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

public enum WorkOutcome {
    COMPLETED, CANCELLED, TIMED_OUT, FAILED;

    public String wireValue() { return name().toLowerCase(java.util.Locale.ROOT); }
    public boolean recordsFailure() { return this == FAILED || this == TIMED_OUT; }

    public static Throwable unwrap(Throwable failure) {
        while ((failure instanceof CompletionException || failure instanceof ExecutionException) && failure.getCause() != null)
            failure = failure.getCause();
        return failure;
    }

    public static WorkOutcome of(Throwable failure) {
        failure = unwrap(failure);
        return failure == null ? COMPLETED : failure instanceof CancellationException ? CANCELLED
            : failure instanceof TimeoutException ? TIMED_OUT : FAILED;
    }
}
