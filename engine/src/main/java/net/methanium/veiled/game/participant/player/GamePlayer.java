package net.methanium.veiled.game.participant.player;

import net.methanium.veiled.game.knowledge.information.delivery.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.knowledge.information.delivery.PlayerKnowledge;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.mechanics.status.StatusInstance;
import net.methanium.veiled.game.mechanics.status.StatusService.PlayerStatuses;

public final class GamePlayer {
    public interface View {
        UUID id();
        int seatIndex();
    }

    private final UUID id;

    private LifeState lifeState = LifeState.ALIVE;
    private boolean connected = true;

    private RoleInstance role;
    private net.methanium.veiled.game.content.role.definition.Team teamOverride;

    private final List<AbilityInstance> abilities =
        new ArrayList<>();

    private final PlayerKnowledge knowledge =
        new PlayerKnowledge();

    private final VotingState votingState;

    private final PlayerStatuses statuses;

    private int seatIndex = -1;
    private int roleGeneration;
    private long lifeRevision;
    private final View view = new View() {
        @Override public UUID id() { return id; }
        @Override public int seatIndex() { return seatIndex; }
    };
    public long lifeRevision() { return lifeRevision; }

    public GamePlayer(UUID id, int deadYesVoteLimit) {
        this(id, deadYesVoteLimit, List.of());
    }

    public GamePlayer(UUID id, int deadYesVoteLimit, List<StatusInstance> statuses) {
        this.id = id;
        this.votingState = new VotingState(deadYesVoteLimit);
        this.statuses = new PlayerStatuses(statuses);
    }

    public View view() { return view; }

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
    public net.methanium.veiled.game.content.role.definition.Team effectiveTeam() { return teamOverride == null ? role.definition().team() : teamOverride; }
    public void setTeamOverride(net.methanium.veiled.game.content.role.definition.Team team) { teamOverride = team; }
    public net.methanium.veiled.game.content.role.definition.Team teamOverride() { return teamOverride; }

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

    public PlayerStatuses statuses() {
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
