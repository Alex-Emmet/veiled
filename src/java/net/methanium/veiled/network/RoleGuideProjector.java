package net.methanium.veiled.network;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.information.InformationValueType;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.network.view.RoleGuideCategory;
import net.methanium.veiled.network.view.RoleGuideEntryView;

public final class RoleGuideProjector {
    private RoleGuideProjector() {}

    public static List<RoleGuideEntryView> project(GameSession session, GamePlayer viewer, String ownRoleId) {
        Set<String> grimoire = latestGrimoireRoles(viewer);
        Set<String> possible = session.possibleRoleIds();
        return session.content().allRoles().stream().map(role -> {
            RoleGuideCategory category = grimoire.contains(role.id())
                ? RoleGuideCategory.GRIMOIRE
                : possible.contains(role.id()) ? RoleGuideCategory.POSSIBLE : RoleGuideCategory.EXISTING;
            return new RoleGuideEntryView(RoleViewProjector.project(role), category,
                role.id().equals(ownRoleId), possible.contains(role.id()));
        }).toList();
    }

    static Set<String> latestGrimoireRoles(GamePlayer viewer) {
        var entries = viewer.knowledge().entries();
        for (int index = entries.size() - 1; index >= 0; index--) {
            var entry = entries.get(index);
            if (entry.value().type() != InformationValueType.GRIMOIRE) continue;
            return entry.value().grimoire().stream().map(value -> value.roleId())
                .collect(Collectors.toUnmodifiableSet());
        }
        return Set.of();
    }
}
