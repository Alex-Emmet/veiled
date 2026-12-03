package net.methanium.veiled.server.lifecycle;

import java.util.concurrent.CompletableFuture;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.infrastructure.world.api.MatchWorlds;
import net.methanium.veiled.infrastructure.world.api.RuntimeCreation;
import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.match.MatchRosterPreparation;
import net.methanium.veiled.server.setup.PublicRosterPreparation;

public sealed interface PendingStartStage {
    enum Idle implements PendingStartStage { NEW, RELEASED }
    record PreparingPublicRoster(PublicRosterPreparation.Job work, MatchRosterPreparation preparation) implements PendingStartStage {}
    record PreparingRoster(WorldIoExecutor.CancellableSubmission<MatchRosterPreparation.Prepared> work) implements PendingStartStage {}
    record OpeningRuntime(RuntimeCreation creation, MatchWorlds worlds, CompletableFuture<Void> ready) implements PendingStartStage {}
    record PreparingRuntime(OpeningRuntime opening, RuntimeMap runtime) implements PendingStartStage {}
    record ConstructingSession(PreparingRuntime preparation, PreparedMatchRuntime prepared) implements PendingStartStage {}
    record PreparingSession(ConstructingSession resources, GameSession session,
            MatchStartParticipants participants) implements PendingStartStage {}
    record Cancelling(PendingStartStage previous, ActiveMatch activation) implements PendingStartStage {}

    default GameSession session() {
        return this instanceof PreparingSession prepared ? prepared.session() : null;
    }

    default MatchStartParticipants participants() {
        return this instanceof PreparingSession prepared ? prepared.participants() : null;
    }

    default CompletableFuture<Void> preparationFinished() {
        return switch (this) {
            case PreparingRoster roster -> roster.work().workerFinished();
            case PreparingSession prepared -> prepared.participants().publicationCheck();
            default -> null;
        };
    }

    default void cancelRoster() {
        if (this instanceof PreparingPublicRoster roster) roster.work().close();
        if (this instanceof PreparingRoster roster) roster.work().cancel();
    }

    private PreparingRuntime preparingRuntime() {
        return switch (this) {
            case PreparingRuntime preparing -> preparing;
            case ConstructingSession constructing -> constructing.preparation();
            case PreparingSession prepared -> prepared.resources().preparation();
            default -> null;
        };
    }

    default RuntimeMap runtime() {
        var preparing = preparingRuntime();
        return preparing == null ? null : preparing.runtime();
    }

    default OpeningRuntime opening() {
        if (this instanceof OpeningRuntime opening) return opening;
        var preparing = preparingRuntime();
        return preparing == null ? null : preparing.opening();
    }

    default CompletableFuture<?> ready() {
        return switch (this) {
            case PreparingPublicRoster roster -> roster.work().completion();
            case PreparingRoster roster -> roster.work().completion();
            default -> {
                var opening = opening();
                yield opening == null ? null : opening.ready();
            }
        };
    }
}
