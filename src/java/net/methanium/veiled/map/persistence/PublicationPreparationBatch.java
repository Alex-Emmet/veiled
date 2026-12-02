package net.methanium.veiled.map.persistence;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;

/** Joins independently owned artifact workers before publication may commit or abort. */
final class PublicationPreparationBatch {
    record Operation(ArtifactKind artifact, Supplier<CompletableFuture<Void>> start) {
        Operation {
            Objects.requireNonNull(artifact);
            Objects.requireNonNull(start);
        }
    }

    private PublicationPreparationBatch() {}

    /** Each supplied future must be fenced by worker completion, including failed and cancelled work. */
    static CompletableFuture<Void> start(List<Operation> operations) {
        operations = List.copyOf(operations);
        var kinds = EnumSet.noneOf(ArtifactKind.class);
        for (var operation : operations) {
            if (!kinds.add(operation.artifact()))
                throw new IllegalArgumentException("Duplicate publication artifact worker: " + operation.artifact());
        }

        var settled = new ArrayList<CompletableFuture<Throwable>>();
        for (var operation : operations) {
            try {
                var completion = Objects.requireNonNull(operation.start().get(), "Missing artifact worker completion");
                settled.add(completion.handle((ignored, failure) -> failure));
            } catch (RuntimeException | Error rejection) {
                settled.add(CompletableFuture.completedFuture(rejection));
                break;
            }
        }

        return CompletableFuture.allOf(settled.toArray(CompletableFuture[]::new)).thenRun(() -> {
            Throwable failure = null;
            for (var completion : settled) {
                Throwable next = unwrap(completion.getNow(null));
                if (next == null) continue;
                if (failure == null) failure = next;
                else if (failure != next) failure.addSuppressed(next);
            }
            if (failure != null) throw new CompletionException(failure);
        }).copy();
    }

    private static Throwable unwrap(Throwable failure) {
        while (failure instanceof CompletionException wrapped && wrapped.getCause() != null)
            failure = wrapped.getCause();
        return failure;
    }
}
