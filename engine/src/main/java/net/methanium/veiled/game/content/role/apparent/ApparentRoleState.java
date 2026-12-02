package net.methanium.veiled.game.content.role.apparent;

import java.util.*;
import net.methanium.veiled.game.content.core.roles.state.ScytheRoute;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;

/** Only the owner's permitted presentation state, never mechanical role memory. */
public final class ApparentRoleState {
    public int poChargeRound = -2;
    public ScytheRoute route;
    public int hunterTrophies;
    public int plagueStartRound;
    public final Set<UUID> infected = new LinkedHashSet<>();
    public final Set<UUID> devoured = new LinkedHashSet<>();
    public final Map<UUID, Integer> poisoned = new LinkedHashMap<>();
    public final Set<String> completedContracts = new LinkedHashSet<>();
    public UUID harbingerTarget;
    public int harbingerRound = -2;
    public boolean perceivedLeader = true;
    public UUID hostage;
    public int hostageOrderRound = -2;
    public final Map<UUID, RoleArchetype> perceivedTeam = new LinkedHashMap<>();
    public UUID perceivedInstigator;
}
