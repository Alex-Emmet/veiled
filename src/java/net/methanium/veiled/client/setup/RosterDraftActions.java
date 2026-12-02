package net.methanium.veiled.client.setup;

import java.util.Arrays;
import java.util.List;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.network.payload.setup.snapshot.SetupPatch;
import net.methanium.veiled.network.view.setup.roster.RoleSetupEntryView;
import net.minecraft.network.chat.Component;

public final class RosterDraftActions {
    private RosterDraftActions() {}

    public static RoleSetupEntryView entry(
            SetupDashboardModel model, String roleId) {
        var view = model.rosterView();
        return view == null ? null : view.roles().stream()
            .filter(value -> value.role().id().equals(roleId))
            .findFirst().orElse(null);
    }

    public static Component countBlockedReason(
            SetupDashboardModel model, RoleArchetype archetype, int delta) {
        if (delta != -1 && delta != 1) {
            throw new IllegalArgumentException("Expected a single count step");
        }
        var blocked = model.editBlockedReason();
        if (blocked != null) return blocked;
        if (model.rosterView() == null) {
            return Component.translatable("screen.veiled.setup.loading");
        }
        long next = (long) model.count(archetype) + delta;
        if (next < 0) {
            return Component.translatable("screen.veiled.roster.count_minimum");
        }
        if (next > SetupPatch.MAX_ROSTER_COUNT) {
            return Component.translatable("screen.veiled.roster.count_limit",
                SetupPatch.MAX_ROSTER_COUNT);
        }
        return null;
    }

    public static Component changeCount(
            SetupDashboardModel model, RoleArchetype archetype, int delta) {
        var blocked = countBlockedReason(model, archetype, delta);
        if (blocked != null) return blocked;

        int[] values = Arrays.stream(RoleArchetype.values())
            .mapToInt(model::count).toArray();
        values[archetype.ordinal()] += delta;
        var counts = new RosterCounts(
            values[RoleArchetype.VILLAGER.ordinal()],
            values[RoleArchetype.BURDENER.ordinal()],
            values[RoleArchetype.ACCOMPLICE.ordinal()],
            values[RoleArchetype.INSTIGATOR.ordinal()],
            values[RoleArchetype.NEUTRAL.ordinal()]);
        model.stage(new SetupPatch(null, null, null, counts, null,
            List.of(), false, List.of()));
        return null;
    }

    public static Component toggleRole(SetupDashboardModel model, String roleId) {
        var blocked = model.editBlockedReason();
        if (blocked != null) return blocked;
        var current = entry(model, roleId);
        if (current == null) {
            return Component.translatable("screen.veiled.roster.role_unavailable");
        }
        model.stage(new SetupPatch(null, null, null, null, null,
            List.of(new SetupPatch.RoleChange(roleId, !model.enabled(current))),
            false, List.of()));
        return null;
    }
}
