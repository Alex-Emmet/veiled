package net.methanium.veiled.game.participant.player;

import net.methanium.veiled.game.knowledge.information.delivery.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.knowledge.information.delivery.PlayerKnowledge;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.Team;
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
    private Team teamOverride;

    private final List<AbilityInstance> abilities =
        new ArrayList<>();
    private final List<AbilityInstance> abilityView = Collections.unmodifiableList(abilities);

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
    public Team effectiveTeam() { return teamOverride == null ? role.definition().team() : teamOverride; }
    public Team teamOverride() { return teamOverride; }
    public List<AbilityInstance> abilities() { return abilityView; }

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

    public static final class RoleMutation {
        private RoleMutation() {}

        public static void initialize(GamePlayer player, RoleInstance role, Team team, List<AbilityInstance> newAbilities) {
            var prepared = List.copyOf(newAbilities);
            player.role = Objects.requireNonNull(role);
            player.teamOverride = team;
            player.abilities.addAll(prepared);
        }

        public static void install(GamePlayer player, int expectedGeneration, RoleInstance role, Team team,
                List<AbilityInstance> replacement) {
            if (player.roleGeneration != expectedGeneration) throw new IllegalStateException("Role generation changed");
            var checkedRole = Objects.requireNonNull(role);
            var checkedAbilities = List.copyOf(replacement);
            int nextGeneration = Math.incrementExact(expectedGeneration);

            player.role = checkedRole;
            player.teamOverride = team;
            player.abilities.clear();
            player.abilities.addAll(checkedAbilities);
            player.roleGeneration = nextGeneration;
        }

        public static void refreshApparentAbilities(GamePlayer player, List<AbilityInstance> replacement) {
            var prepared = List.copyOf(replacement);
            player.abilities.clear();
            player.abilities.addAll(prepared);
        }

        public static void grant(GamePlayer player, AbilityInstance ability) {
            player.abilities.add(Objects.requireNonNull(ability));
        }

        public static void revoke(GamePlayer player, UUID ability) {
            player.abilities.removeIf(value -> value.instanceId().equals(ability));
        }

        public static void changeTeam(GamePlayer player, Team team) { player.teamOverride = team; }
    }

}
