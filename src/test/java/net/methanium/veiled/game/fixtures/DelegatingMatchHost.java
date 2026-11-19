package net.methanium.veiled.game.fixtures;

import net.methanium.veiled.game.session.contract.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.contract.MatchHost;
import net.methanium.veiled.game.session.contract.MatchPresentation;
import net.methanium.veiled.game.session.contract.MatchViews;

import java.util.UUID;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.PlayerMovementPort;
import net.methanium.veiled.position.RuntimePositionPlan;

public class DelegatingMatchHost implements MatchHost {
    private final FakeMatchHost delegate = new FakeMatchHost();

    public RuntimePositionPlan runtimePositions() { return delegate.runtimePositions(); }
    public PlayerMovementPort movement() { return delegate.movement(); }
    public long currentTick() { return delegate.currentTick(); }
    public String playerName(UUID id) { return delegate.playerName(id); }
    public void beginEvening() { delegate.beginEvening(); }
    public void freezeAtMidnight() { delegate.freezeAtMidnight(); }
    public void beginMorning() { delegate.beginMorning(); }
    public void initializeParticipant(UUID id, PositionRegion house) { delegate.initializeParticipant(id, house); }
    public void prepareReconnectedParticipant(UUID id) { delegate.prepareReconnectedParticipant(id); }
    public void enforceRestrictedInventory(UUID id) { delegate.enforceRestrictedInventory(id); }
    public void releaseParticipant(UUID id) { delegate.releaseParticipant(id); }
    public String runtimeWorldId() { return delegate.runtimeWorldId(); }
    public net.methanium.veiled.game.history.output.MatchHistoryOutput createJournal(GameSession session) {
        return delegate.createJournal(session);
    }
    public void openJournal(GameSession session, net.methanium.veiled.game.history.output.MatchHistoryOutput journal) {
        delegate.openJournal(session, journal);
    }
    public MatchPresentation presentation(GameSession session) { return delegate.presentation(session); }
    public MatchViews views(GameSession session) { return delegate.views(session); }
}
