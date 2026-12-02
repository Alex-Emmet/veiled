package net.methanium.veiled.infrastructure.world.api;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.PublishedMatchSource;
import net.methanium.veiled.infrastructure.world.preparation.MatchPreparationProgress;
import net.methanium.veiled.infrastructure.world.preparation.PreparationLimits;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTimeouts;
import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.runtime.RuntimeMap;

public interface MatchWorlds extends RuntimeReleaseWorlds {
    CompletableFuture<RuntimeMap> createMatchWorldAsync(MapDefinition map, MatchId matchId);
    // Consumes the source on entry, including when creation is rejected.
    CompletableFuture<RuntimeMap> createMatchWorldAsync(ResolvedMatchSource source, MatchId matchId);
    default CompletableFuture<RuntimeMap> createMatchWorldAsync(PublishedMatchSource source, MatchId matchId) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Immutable match publications are unavailable"));
    }
    default CompletableFuture<RuntimeMap> createMatchWorldAsync(MapDefinition map, MatchId matchId,
            Consumer<MatchPreparationProgress> progress) {
        return createMatchWorldAsync(map, matchId);
    }
    default CompletableFuture<RuntimeMap> createMatchWorldAsync(ResolvedMatchSource source, MatchId matchId,
            Consumer<MatchPreparationProgress> progress) {
        return createMatchWorldAsync(source, matchId);
    }
    default CompletableFuture<RuntimeMap> createMatchWorldAsync(PublishedMatchSource source, MatchId matchId,
            Consumer<MatchPreparationProgress> progress) {
        return createMatchWorldAsync(source, matchId);
    }
    default CompletableFuture<Void> verifyPublishedMatch(RuntimeMap runtime, PublishedMatchSource source) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Immutable match publications are unavailable"));
    }
    void cancelMatchWorldCreation(MatchId matchId);
    CompletableFuture<PreparedMatchRuntime> prepareMatchWorld(RuntimeMap runtime, Consumer<MatchPreparationProgress> progress);
    void cancelPreparation(RuntimeMap runtime);
    void activatePreparedRuntime(RuntimeMap runtime);
    PreparationTimeouts preparationTimeouts();
    PreparationLimits preparationLimits();
}
