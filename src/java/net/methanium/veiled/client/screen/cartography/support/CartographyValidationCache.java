package net.methanium.veiled.client.screen.cartography.support;

import java.util.HashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.map.cartography.editing.CartographyIssueTarget;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;

public final class CartographyValidationCache {
    public enum Status { MISSING, PENDING, READY, FAILED }

    public record Result(Status status, Set<String> invalidPages) {}

    private static final String TASK = "document_validation";
    private static final Result MISSING = new Result(Status.MISSING, Set.of());
    private static final Result PENDING = new Result(Status.PENDING, Set.of());
    private static final Result FAILED = new Result(Status.FAILED, Set.of());

    private record Request(String identity, long revision, CartographyDefinition document) {}

    private final CartographyEditorJobs jobs;
    private final Runnable changed;
    private Request request;
    private Result result = MISSING;

    public CartographyValidationCache(CartographyEditorJobs jobs, Runnable changed) {
        this.jobs = jobs;
        this.changed = changed;
    }

    public Result update(String identity, long revision, CartographyDefinition document, BooleanSupplier current) {
        if (document == null) {
            reset();
            return result;
        }
        if (request != null && request.identity().equals(identity)
                && request.revision() == revision && request.document() == document) return result;

        var captured = new Request(identity, revision, document);
        request = captured;
        result = PENDING;
        jobs.submit(TASK, () -> invalidPages(document), (invalid, failure) -> {
            if (request != captured) return;
            if (!current.getAsBoolean()) {
                request = null;
                result = MISSING;
                return;
            }
            result = failure == null ? new Result(Status.READY, invalid) : FAILED;
            changed.run();
        });
        return result;
    }

    public void reset() {
        if (request == null) return;

        request = null;
        result = MISSING;
        jobs.cancel(TASK);
    }

    private static Set<String> invalidPages(CartographyDefinition document) {
        var invalid = new HashSet<String>();
        for (var issue : new CartographyValidator().validate(document).issues()) {
            var target = CartographyIssueTarget.resolve(document, issue.path());
            if (target != null) invalid.add(target.pageId());
        }
        return Set.copyOf(invalid);
    }
}
