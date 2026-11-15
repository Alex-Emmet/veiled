package net.methanium.veiled.game.player;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.information.PlayerKnowledge;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.status.StatusInstance;

public final class GamePlayer {
    private final UUID id;

    private LifeState lifeState = LifeState.ALIVE;
    private boolean connected = true;

    private RoleInstance role;
    private net.methanium.veiled.game.role.Team teamOverride;

    private final List<AbilityInstance> abilities =
        new ArrayList<>();

    private final PlayerKnowledge knowledge =
        new PlayerKnowledge();

    private final VotingState votingState;

    private final List<StatusInstance> statuses =
        new ArrayList<>();

    private int seatIndex = -1;
    private int roleGeneration;
    private long lifeRevision;
    public long lifeRevision() { return lifeRevision; }

    public GamePlayer(
        UUID id,
        int deadYesVoteLimit
    ) {
        this.id = id;
        this.votingState =
            new VotingState(deadYesVoteLimit);
    }

    public UUID id() {
        return id;
    }

    public boolean alive() {
        return lifeState == LifeState.ALIVE;
    }

    public LifeState lifeState() {
        return lifeState;
    }

    public void markDead() {
        if (lifeState == LifeState.DEAD) {
            return;
        }

        lifeState = LifeState.DEAD;
        lifeRevision++;
    }

    public void revive() {
        if (lifeState == LifeState.DEAD) lifeRevision++;
        lifeState = LifeState.ALIVE;
    }

    public RoleInstance role() {
        return role;
    }
    public net.methanium.veiled.game.role.Team effectiveTeam() { return teamOverride == null ? role.definition().team() : teamOverride; }
    public void setTeamOverride(net.methanium.veiled.game.role.Team team) { teamOverride = team; }
    public net.methanium.veiled.game.role.Team teamOverride() { return teamOverride; }

    public void setRole(RoleInstance role) {
        this.role = role;
    }

    public List<AbilityInstance> abilities() {
        return abilities;
    }

    public PlayerKnowledge knowledge() {
        return knowledge;
    }

    public VotingState voting() {
        return votingState;
    }

    public List<StatusInstance> statuses() {
        return statuses;
    }

    public boolean connected() {
        return connected;
    }

    public void setConnected(boolean connected) {
        this.connected = connected;
    }

    public int seatIndex() {
        return seatIndex;
    }

    public void setSeatIndex(int seatIndex) {
        this.seatIndex = seatIndex;
    }

    public int roleGeneration() { return roleGeneration; }

    public int nextRoleGeneration() { return ++roleGeneration; }

}
