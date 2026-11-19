package net.methanium.veiled.client.screen.setup.roster;

import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.setup.ClientSetupSnapshotState;
import net.methanium.veiled.network.view.setup.roster.RoleSetupEntryView;
import net.minecraft.network.chat.Component;

public final class RosterEntryPresentation {
    private RosterEntryPresentation() {}

    public static boolean validationCurrent(SetupDashboardModel model) {
        if (!ClientSetupSnapshotState.revisionsCurrent()) return false;
        if (!model.dirty()) return true;
        var preview = model.preview();
        return preview != null && preview.roster() != null
            && model.error() == null;
    }

    public static Component eligibility(SetupDashboardModel model,
            RoleSetupEntryView entry) {
        if (!model.enabled(entry)) {
            return Component.translatable("screen.veiled.roster_setup.disabled");
        }
        if (!validationCurrent(model)) {
            return Component.translatable(model.error() == null
                ? "screen.veiled.roster_setup.checking"
                : "screen.veiled.roster.validation_unavailable");
        }
        return Component.translatable("screen.veiled.roster_setup."
            + (entry.impossible() ? "impossible"
                : entry.guaranteed() ? "guaranteed" : "possible"));
    }

    public static Component toggleTooltip(SetupDashboardModel model,
            RoleSetupEntryView entry) {
        var blocked = model.editBlockedReason();
        if (blocked != null) return blocked;
        return Component.translatable(model.enabled(entry)
            ? "tooltip.veiled.roster.role.disable"
            : "tooltip.veiled.roster.role.enable");
    }
}
