package net.methanium.veiled.server.match;

import net.methanium.veiled.game.session.state.*;

import java.util.HashSet;
import java.util.UUID;
import java.util.function.Predicate;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationGuidancePolicy;
import net.minecraft.core.BlockPos;

/** Projects only effective guidance permissions. Ownership-restricted phases have no guidance. */
public final class NavigationAccessProjector {
    private final Predicate<BlockPos> nightLocked;
    public NavigationAccessProjector(Predicate<BlockPos> nightLocked) { this.nightLocked = nightLocked; }

    public NavigationAccessSnapshot forPlayer(GameSession session, UUID playerId, List<BlockPos> portals, long revision) {
        boolean permitted = NavigationGuidancePolicy.permitted(session.phase())
            && session.players().stream().anyMatch(player -> player.id().equals(playerId));
        return project(portals, revision, permitted);
    }

    /** Caller has already established that every recipient is a session member. */
    public NavigationAccessSnapshot forMembers(GameSession session, List<BlockPos> portals) {
        return project(portals, 0, NavigationGuidancePolicy.permitted(session.phase()));
    }

    private NavigationAccessSnapshot project(List<BlockPos> portals, long revision, boolean permitted) {
        var blocked = new HashSet<Integer>();
        if (permitted) for (int i = 0; i < portals.size(); i++)
            if (nightLocked.test(portals.get(i))) blocked.add(i);
        return new NavigationAccessSnapshot(revision, permitted, blocked);
    }
}
