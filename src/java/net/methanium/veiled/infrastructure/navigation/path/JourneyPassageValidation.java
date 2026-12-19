package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import net.methanium.veiled.infrastructure.navigation.path.PathJourneyPlanner.Result;

final class JourneyPassageValidation {
    @FunctionalInterface
    interface BlockedPassage {
        Result apply(PathPassage passage) throws IOException;
    }

    private final PathGraphAccess assets;
    private final PathPassage.Gate gate;
    private long validationOffset, validatedSegments;

    JourneyPassageValidation(PathGraphAccess assets, PathSearchContext context) {
        this.assets = assets;
        gate = new PathPassage.Gate(assets, context);
    }

    Result advance(JourneyPassages passages, RoadDetour detour, PathWork work, long requiredSegments,
            BlockedPassage blocked) throws IOException {
        while (validatedSegments < requiredSegments && validationOffset < passages.size() && work.available()) {
            var passage = passages.get(validationOffset);
            var replacement = detour.replacement();
            if (replacement != null && replacement.replaces(passage)) {
                work.spend(1);
                validatedSegments = Math.addExact(validatedSegments, replacement.route().segments().size());
                validationOffset++;
                continue;
            }
            if (passage.firstPiece() != 0) {
                work.spend(1);
                validationOffset++;
                continue;
            }
            int before = work.remaining();
            long remaining = requiredSegments - validatedSegments;
            var availability = gate.check(passage, work, remaining);
            if (availability == PathPassage.Availability.INCOMPLETE && gate.segments() >= remaining) return null;
            if (work.remaining() == before) work.spend(1);
            switch (availability) {
                case MISSING -> { return new Result.AwaitingPaths(passages.requestedGeometry(assets, validationOffset, gate.chunk(), work.checkpoint())); }
                case INCOMPLETE -> { return new Result.Incomplete(); }
                case ALLOWED -> {
                    validatedSegments = Math.addExact(validatedSegments, gate.segments());
                    validationOffset++;
                }
                case BLOCKED -> { return blocked.apply(passage); }
            }
        }
        return validatedSegments >= requiredSegments || validationOffset == passages.size() ? null : new Result.Incomplete();
    }

    boolean complete(JourneyPassages passages) { return validationOffset == passages.size(); }

    void reset() {
        validationOffset = 0;
        validatedSegments = 0;
    }
}
