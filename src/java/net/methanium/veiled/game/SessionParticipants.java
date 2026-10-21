package net.methanium.veiled.game;

import java.util.UUID;

import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.lifecycle.MatchLifecycleController;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.position.PositionAssignments;
import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.game.setup.MatchSetupService;

final class SessionParticipants {
    private final GameSession session;
    private final MatchLifecycleController lifecycle;
    private final MatchSetupService setup;
    private final SessionShutdown shutdown;

    SessionParticipants(GameSession session, MatchLifecycleController lifecycle, SessionShutdown shutdown) {
        this.session = session;
        this.lifecycle = lifecycle;
        this.shutdown = shutdown;
        setup = new MatchSetupService(session);
    }

    void start() {
        lifecycle.initializeTick(session.host().currentTick());
        setup.initialize(session.roster());
        captureInitialPlayerState();
        session.openJournal();
        initializeParticipants();
        shutdown.presentationStarted = true;
        session.presentation().beginMatch();
        session.audit("match_seed", Long.toString(session.seed()));
        session.audit("role_assignment", session.roster().assignments().toString());
        session.journal().beginInitialInformation();
        session.resolveEvent(new GameEvent.GameStarted());
        lifecycle.beginInitialNight();
        for (GamePlayer player : session.players()) {
            session.presentation().splash(player.id(), player.role().apparentDefinition().nameTranslationKey(),
                "splash.veiled.role.subtitle");
        }
    }

    private void captureInitialPlayerState() {
        for (GamePlayer player : session.playersBySeat()) {
            var actual = player.role().startingDefinition();
            var apparent = player.role().apparentDefinition();
            session.ledger().initialPlayer(session.factContext(), new net.methanium.veiled.game.history.PlayerInitialState(
                player.id(), session.playerName(player.id()), player.seatIndex(),
                new net.methanium.veiled.game.history.RoleSnapshot(actual.id(), actual.team(), actual.archetype()),
                new net.methanium.veiled.game.history.RoleSnapshot(apparent.id(), apparent.team(), apparent.archetype())));
        }
    }

    private void initializeParticipants() {
        for (GamePlayer gamePlayer : session.players()) {
            session.positionController().assign(gamePlayer.id(), PositionAssignments.hardRoom(
                PositionKind.HOUSE, session.slot(gamePlayer).house(), session.runtimePositions().houseRoom(gamePlayer.seatIndex())));
            session.host().initializeParticipant(gamePlayer.id(), session.slot(gamePlayer).house());
        }
    }

    void restoreMatchState(UUID playerId) {
        GamePlayer gamePlayer =
            session.findPlayer(playerId);

        if (gamePlayer == null) {
            return;
        }

        session.host().prepareReconnectedParticipant(gamePlayer.id());

        session.positionController().teleportToAssignment(gamePlayer.id());

        session.presentation().restoreParticipant(playerId);
        session.presentation().setNomineeGlow(gamePlayer.id(), session.phase() == MatchPhase.MEETING
            && gamePlayer.id().equals(session.meeting().currentNominee()));
        session.host().enforceRestrictedInventory(gamePlayer.id());
        session.views().resynchronize(gamePlayer.id());
    }

}
