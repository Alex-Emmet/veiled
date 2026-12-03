package net.methanium.veiled.server.lifecycle;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.infrastructure.world.api.MatchWorlds;
import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;
import net.methanium.veiled.server.connection.ClientReadinessTracker;
import net.methanium.veiled.server.connection.ParticipantInitializationQueue;

public final class MatchStartParticipants implements AutoCloseable {
    private sealed interface Stage permits Rules, Initializing, AwaitingReadiness, CommittingActivation {}
    private enum Rules implements Stage { WAITING, JOURNAL_OPENING }
    public record Initializing(ParticipantInitializationQueue players, ClientReadinessTracker clients) implements Stage {}
    private record AwaitingReadiness(Initializing participants, PendingPortalPreparation portals,
            PublicationCheck publication) implements Stage {}
    private record CommittingActivation(Initializing participants, PendingPortalPreparation portals,
            PublicationCheck publication) implements Stage {}

    private static final class PublicationCheck {
        private CompletableFuture<Void> completion;

        boolean ready(Supplier<CompletableFuture<Void>> start) {
            if (completion == null) completion = start.get();
            if (!completion.isDone()) return false;
            completion.join();
            return true;
        }
    }

    private Stage stage = Rules.WAITING;

    public boolean rulesPending() { return stage == Rules.WAITING; }

    public void rulesPrepared() {
        if (!rulesPending()) throw new IllegalStateException("Startup rules are already prepared");
        stage = Rules.JOURNAL_OPENING;
    }

    public Initializing initialize(GameSession session) {
        if (stage != Rules.JOURNAL_OPENING) throw new IllegalStateException("Startup rules are not prepared");
        var players = session.playersBySeat().stream().map(GamePlayer::id).toList();
        var initialization = new Initializing(new ParticipantInitializationQueue(players, session::initializeParticipant),
            new ClientReadinessTracker(session.matchId().value(), players));
        stage = initialization;
        return initialization;
    }

    public Initializing initializing() {
        return switch (stage) {
            case Rules ignored -> null;
            case Initializing participants -> participants;
            case AwaitingReadiness readiness -> readiness.participants();
            case CommittingActivation activation -> activation.participants();
        };
    }

    public PendingPortalPreparation preparePortals(GameSession session, PreparedMatchRuntime runtime, MatchWorlds worlds) {
        if (stage instanceof Initializing participants)
            stage = new AwaitingReadiness(participants, new PendingPortalPreparation(session, runtime, worlds, participants.clients()),
                new PublicationCheck());
        var portals = portals();
        if (portals == null) throw new IllegalStateException("Participants are not initialized");
        return portals;
    }

    public PendingPortalPreparation portals() {
        return switch (stage) {
            case AwaitingReadiness readiness -> readiness.portals();
            case CommittingActivation activation -> activation.portals();
            default -> null;
        };
    }

    public boolean verifyPublication(Supplier<CompletableFuture<Void>> check) {
        return switch (stage) {
            case AwaitingReadiness readiness -> readiness.publication().ready(check);
            case CommittingActivation activation -> activation.publication().ready(check);
            default -> throw new IllegalStateException("Startup readiness is not owned");
        };
    }

    public CompletableFuture<Void> publicationCheck() {
        return switch (stage) {
            case AwaitingReadiness readiness -> readiness.publication().completion;
            case CommittingActivation activation -> activation.publication().completion;
            default -> null;
        };
    }

    public boolean committing() { return stage instanceof CommittingActivation; }

    public void beginCommit() {
        if (!(stage instanceof AwaitingReadiness readiness)) throw new IllegalStateException("Startup readiness is not owned");
        readiness.portals().transfer();
        stage = new CommittingActivation(readiness.participants(), readiness.portals(), new PublicationCheck());
    }

    @Override public void close() {
        if (stage instanceof AwaitingReadiness readiness) readiness.portals().close();
    }
}
