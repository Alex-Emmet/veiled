package net.methanium.veiled.client.screen.setup.room;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.methanium.veiled.network.payload.setup.room.LobbyActionResultPayload;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface;
import net.methanium.veiled.network.view.setup.room.LobbyAdminAction;
import net.methanium.veiled.network.view.setup.room.LobbyDiagnosticView;
import net.methanium.veiled.network.view.setup.room.LobbyPresence;
import net.methanium.veiled.network.view.setup.room.LobbyStatusView;
import net.methanium.veiled.network.view.setup.room.RoomPlayerView;
import net.methanium.veiled.network.view.setup.room.RoomView;
import net.minecraft.network.chat.Component;

public final class LobbyStatusPresenter {
    private LobbyStatusPresenter() {}

    public static boolean available(RoomView room, UUID player) {
        if (room == null || room.surface() != PlayerSurface.PUBLIC_LOBBY || room.lobbyStatus().isEmpty()) return false;
        var presence = presence(room, player);
        return presence != LobbyPresence.EDITOR && presence != LobbyPresence.PREVIEW;
    }

    public static Component compact(RoomView room, UUID player) {
        var status = room.lobbyStatus().orElseThrow();
        var presence = presence(room, player);
        if (presence == LobbyPresence.TRANSITIONING && status.destination() != LobbyStatusView.Destination.UNAVAILABLE)
            return Component.translatable("lobby.veiled.placement.transitioning");
        if (status.destination() == LobbyStatusView.Destination.FALLBACK) return null;
        return typed("lobby.veiled.destination.", status.destination());
    }

    public static List<Component> details(RoomView room, UUID player, boolean pending, LobbyActionResultPayload.Status feedback) {
        var status = room.lobbyStatus().orElseThrow();
        var lines = new ArrayList<Component>();
        if (status.destination() != LobbyStatusView.Destination.FALLBACK)
            lines.add(typed("lobby.veiled.destination.", status.destination()));
        lines.add(typed("lobby.veiled.placement.", presence(room, player)));
        if (status.destination() == LobbyStatusView.Destination.RECOVERY || status.destination() == LobbyStatusView.Destination.UNAVAILABLE) {
            if (status.lifecycle() != LobbyStatusView.Lifecycle.DISABLED) lines.add(typed("lobby.veiled.status.", status.lifecycle()));
        }
        if (status.tutorialAdmission() != LobbyStatusView.TutorialAdmission.NOT_REQUIRED
                && status.tutorialAdmission() != LobbyStatusView.TutorialAdmission.READY) {
            lines.add(typed("lobby.veiled.tutorial.", status.tutorialAdmission()));
        }
        status.administration().ifPresent(admin -> {
            var restart = admin.nextRestart();
            if (restart.availability() == net.methanium.veiled.network.view.setup.room.LobbyAdminView.SelectionAvailability.UNREAD) {
                lines.add(Component.translatable("lobby.veiled.selection.unavailable"));
            } else if (restart.enabled()) {
                restart.target().ifPresent(id -> lines.add(Component.translatable("lobby.veiled.release.selected", id)));
            } else {
                lines.add(Component.translatable("lobby.veiled.selection.disabled"));
                restart.target().ifPresent(id -> lines.add(Component.translatable("lobby.veiled.selection.remembered", id)));
            }
            if (restart.availability() != net.methanium.veiled.network.view.setup.room.LobbyAdminView.SelectionAvailability.UNREAD) {
                lines.add(Component.translatable("lobby.veiled.selection.stability", restart.stabilityMillis()));
            }
            if (restart.availability() == net.methanium.veiled.network.view.setup.room.LobbyAdminView.SelectionAvailability.OFFLINE_DECOMMISSION_REQUIRED) {
                lines.add(Component.translatable("error.veiled.lobby.offline_decommission_required"));
            }
            admin.installedRelease().ifPresent(id -> lines.add(Component.translatable("lobby.veiled.release.installed", id)));
            admin.readyRelease().ifPresent(id -> lines.add(Component.translatable("lobby.veiled.release.ready", id)));
            admin.stableRelease().ifPresent(id -> lines.add(Component.translatable("lobby.veiled.release.stable", id)));
            restart.unresolvedOperation().ifPresent(id -> {
                lines.add(Component.translatable("lobby.veiled.selection.unresolved"));
                lines.add(Component.translatable("lobby.veiled.diagnostic.incident", id.toString()));
            });
            if (admin.preparationStep() != net.methanium.veiled.network.view.setup.room.LobbyAdminView.PreparationStep.NONE)
                lines.add(typed("lobby.veiled.preparation.", admin.preparationStep()));
            if (admin.installedRelease().isPresent()) lines.add(typed("lobby.veiled.stability.", admin.stability()));
            if (admin.cleanupPending()) lines.add(Component.translatable("lobby.veiled.finalization.cleanup_pending"));
            else if (admin.finalization() != net.methanium.veiled.network.view.setup.room.LobbyAdminView.Finalization.NOT_REQUIRED)
                lines.add(typed("lobby.veiled.finalization.", admin.finalization()));
            admin.operationalFailure().ifPresent(value -> appendDiagnostic(lines, value));
            admin.finalizationFailure().ifPresent(value -> appendDiagnostic(lines, value));
            if (pending) lines.add(Component.translatable("lobby.veiled.action.pending"));
            else if (feedback != null) lines.add(feedback(feedback));
        });
        return List.copyOf(lines);
    }

    public static Component action(LobbyAdminAction action) { return typed("lobby.veiled.action.", action); }

    public static Component feedback(LobbyActionResultPayload.Status status) { return typed("lobby.veiled.action.", status); }

    private static void appendDiagnostic(List<Component> lines, LobbyDiagnosticView diagnostic) {
        lines.add(typed("lobby.veiled.diagnostic.", diagnostic.reason()));
        diagnostic.incidentId().ifPresent(id -> lines.add(Component.translatable("lobby.veiled.diagnostic.incident", id.toString())));
    }

    private static LobbyPresence presence(RoomView room, UUID player) {
        if (player == null) return LobbyPresence.TRANSITIONING;
        var own = room.player(player);
        return own == null ? LobbyPresence.TRANSITIONING : own.presence();
    }

    private static Component typed(String prefix, Enum<?> value) {
        return Component.translatable(prefix + value.name().toLowerCase(Locale.ROOT));
    }
}
