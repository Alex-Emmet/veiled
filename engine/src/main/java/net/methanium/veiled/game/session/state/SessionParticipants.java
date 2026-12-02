package net.methanium.veiled.game.session.state;

import net.methanium.veiled.game.history.output.CommittedHistoryBatch;

import net.methanium.veiled.game.session.lifecycle.*;

import java.util.UUID;
import java.util.List;

import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.session.lifecycle.MatchLifecycleController;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.position.PositionAssignments;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.game.content.setup.MatchSetupService;

final class SessionParticipants {
    private final GameSession session;
    private final MatchLifecycleController lifecycle;
    private final MatchSetupService setup;
    private final SessionShutdown shutdown;
    private final List<GamePlayer.View> views;
    private enum StartupState { NEW, PREPARED, ACTIVATING, ACTIVE, TERMINAL }
    private StartupState state = StartupState.NEW;
    private final java.util.Set<UUID> initialized = new java.util.HashSet<>();

    SessionParticipants(GameSession session, MatchLifecycleController lifecycle, SessionShutdown shutdown) {
        this.session = session;
        this.lifecycle = lifecycle;
        this.shutdown = shutdown;
        views = session.players().stream().map(GamePlayer::view).toList();
        setup = new MatchSetupService(session);
    }

    List<GamePlayer.View> views() { return views; }

    static net.methanium.veiled.map.model.position.PlayerSlot slot(
            net.methanium.veiled.game.session.contract.MatchMap map, GamePlayer player) {
        int index = player.seatIndex();
        if (index < 0 || index >= map.playerSlots().size()) {
            throw new IllegalStateException("Player has invalid seat index: " + player.id() + " -> " + index);
        }
        return map.playerSlots().get(index);
    }

    void start() {
        prepareRules();
        for (GamePlayer player : session.players()) initializeParticipant(player.id());
        activate();
    }

    void prepareRules() {
        if (state != StartupState.NEW) throw new IllegalStateException("Session was already prepared");
        setup.initialize(session.roster());
        captureInitialPlayerState();
        session.openJournal();
        for (GamePlayer player : session.players()) session.positionController().assign(player.id(), PositionAssignments.hardRoom(
            PositionKind.HOUSE, session.slot(player).house(), session.runtimePositions().houseRoom(player.seatIndex())));
        state = StartupState.PREPARED;
    }

    void initializeParticipant(UUID id) {
        if (!awaitingActivation()) throw new IllegalStateException("Session is not prepared");
        requireJournalReady();
        GamePlayer player = session.requireParticipant(id);
        session.host().initializeParticipant(id, session.slot(player).house());
        initialized.add(id);
    }

    void activate() {
        prepareActivation();
        if (session.phase() == MatchPhase.GAME_END) commitTerminalActivation(session.host().currentTick());
        else commitActivation(session.host().currentTick());
    }

    void prepareActivation() {
        if (state != StartupState.PREPARED) throw new IllegalStateException("Session is not prepared");
        requireJournalReady();
        if (initialized.size() != session.players().size()) throw new IllegalStateException("Participants are not initialized");
        lifecycle.initializeActivationClock(session.host().currentTick());
        state = StartupState.ACTIVATING;
        shutdown.presentationStarted = true;
        session.presentation().beginMatch();
        session.audit("match_seed", Long.toString(session.seed()));
        session.audit("role_assignment", session.roster().assignments().toString());
        session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.PhaseStarted(CommittedHistoryBatch.Phase.INITIAL_INFORMATION)));
        session.resolveEvent(new GameEvent.GameStarted());
        lifecycle.beginInitialNight();
        for (GamePlayer player : session.players()) {
            session.presentation().notice(player.id(), new net.methanium.veiled.game.session.contract.MatchNotice(net.methanium.veiled.game.session.contract.MatchNotice.Kind.ROLE_ASSIGNMENT, player.role().apparentDefinition().nameTranslationKey(), "splash.veiled.role.subtitle", "", "role_assignment"));
        }
    }

    private void requireJournalReady() {
        if (!session.journal().ready().isDone()) throw new IllegalStateException("Journal is opening");
        session.journal().ready().join();
    }

    private void requireActivating() {
        if (state != StartupState.ACTIVATING) throw new IllegalStateException("Session is not activating");
    }

    void requireActivationCommit(long tick) {
        session.host().requireOwnerThread();
        requireActivating();
        lifecycle.validateActivationSample(tick);
    }

    void commitActivation(long tick) {
        requireActivating();
        lifecycle.releaseActivationClock(tick);
        state = StartupState.ACTIVE;
    }

    void commitTerminalActivation(long tick) {
        requireActivating();
        lifecycle.releaseActivationClock(tick);
        state = StartupState.TERMINAL;
    }

    boolean awaitingActivation() { return state == StartupState.PREPARED || state == StartupState.ACTIVATING; }

    boolean inputsCommitted() { return state == StartupState.ACTIVE; }

    void activateForTesting() { state = StartupState.ACTIVE; }

    private void captureInitialPlayerState() {
        for (GamePlayer player : session.playersBySeat()) {
            var actual = player.role().startingDefinition();
            var apparent = player.role().apparentDefinition();
            session.ledger().initialPlayer(session.factContext(), new net.methanium.veiled.game.history.role.PlayerInitialState(
                player.id(), session.playerName(player.id()), player.seatIndex(),
                new net.methanium.veiled.game.history.role.RoleSnapshot(actual.id(), actual.team(), actual.archetype()),
                new net.methanium.veiled.game.history.role.RoleSnapshot(apparent.id(), apparent.team(), apparent.archetype())));
        }
    }

    void restoreMatchState(UUID playerId) {
        GamePlayer gamePlayer =
            session.findPlayer(playerId);

        if (gamePlayer == null) {
            return;
        }

        session.host().prepareReconnectedParticipant(gamePlayer.id());
        session.host().restoreMatchInventory(session, gamePlayer.id());

        session.positionController().teleportToAssignment(gamePlayer.id());

        session.presentation().restoreParticipant(playerId);
        session.presentation().setNomineeGlow(gamePlayer.id(), session.phase() == MatchPhase.MEETING
            && gamePlayer.id().equals(session.meeting().currentNominee()));
        session.host().enforceRestrictedInventory(gamePlayer.id());
        session.choices().restorePrivateInput(playerId);
        session.views().resynchronize(gamePlayer.id());
    }

}
