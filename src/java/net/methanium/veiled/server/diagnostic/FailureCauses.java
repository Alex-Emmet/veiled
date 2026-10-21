package net.methanium.veiled.server.diagnostic;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

public final class FailureCauses {
    private FailureCauses() {}

    public static Throwable unwrap(Throwable failure) {
        Throwable current = failure;
        while ((current instanceof CompletionException || current instanceof ExecutionException)
                && current.getCause() != null) current = current.getCause();
        return current;
    }
}
