package net.methanium.veiled.client.setup;

import java.util.Objects;
import java.util.Optional;
import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload;
import net.methanium.veiled.network.view.setup.room.MatchSetupView;
import net.methanium.veiled.network.view.setup.roster.RoleSetupEntryView;
import net.methanium.veiled.network.view.setup.roster.RosterSetupView;
import net.methanium.veiled.network.view.setup.settings.GameSettingsView;

public final class ClientSetupSnapshotState {
    public enum Acceptance { REJECTED, UNCHANGED, INSTALLED }

    private static SetupSnapshotPayload current;

    private ClientSetupSnapshotState() {}

    public static SetupSnapshotPayload current() { return current; }

    public static SetupSnapshotPayload available() {
        var room = ClientRoomState.view();
        return room != null && room.capabilities().editSetup() && current != null && room.roomEpoch().equals(current.roomEpoch()) ? current : null;
    }

    public static boolean revisionsCurrent() {
        var snapshot = available();
        var room = ClientRoomState.view();
        return snapshot != null && snapshot.configRevision() == room.configRevision()
            && snapshot.editorContextRevision() == room.editorContextRevision() && snapshot.rosterRevision() == room.rosterRevision();
    }

    public static Acceptance accept(SetupSnapshotPayload incoming) {
        var room = ClientRoomState.view();
        if (room == null || !room.roomEpoch().equals(incoming.roomEpoch()) || !room.capabilities().editSetup())
            return Acceptance.REJECTED;
        if (incoming.matchSetup() == null || incoming.rosterSetup() == null
                || incoming.rosterSetup().playerCount() != incoming.matchSetup().roster().playerCount()
                || incoming.gameSettings() != null && (incoming.gameSettings().mapId() == null
                    || !incoming.gameSettings().mapId().equals(incoming.matchSetup().selectedMapId())))
            return Acceptance.REJECTED;
        if (current != null && incoming.roomEpoch().equals(current.roomEpoch())) {
            if (incoming.revision() < current.revision()) return Acceptance.REJECTED;
            if (incoming.revision() == current.revision()) {
                return sameContent(current, incoming) ? Acceptance.UNCHANGED : Acceptance.REJECTED;
            }
        }
        current = incoming;
        return Acceptance.INSTALLED;
    }

    private static boolean sameContent(SetupSnapshotPayload left, SetupSnapshotPayload right) {
        // The epoch and revision already match. The request ID can change on every read.
        return left.configRevision() == right.configRevision()
            && left.editorContextRevision() == right.editorContextRevision()
            && left.rosterRevision() == right.rosterRevision()
            && left.matchSetup().equals(right.matchSetup())
            && left.rosterSetup().equals(right.rosterSetup())
            && Objects.equals(left.gameSettings(), right.gameSettings())
            && left.matchPresets().equals(right.matchPresets())
            && left.matchPresetLoadFailed() == right.matchPresetLoadFailed();
    }

    public static MatchSetupView match() {
        var snapshot = available();
        return snapshot == null ? null : snapshot.matchSetup();
    }

    public static RosterSetupView roster() {
        var snapshot = available();
        return snapshot == null ? null : snapshot.rosterSetup();
    }

    public static GameSettingsView settings() {
        var snapshot = available();
        return snapshot == null ? null : snapshot.gameSettings();
    }

    public static Optional<RoleSetupEntryView> entry(String roleId) {
        var roster = roster();
        return roster == null ? Optional.empty() : roster.roles().stream()
            .filter(entry -> entry.role().id().equals(roleId)).findFirst();
    }

    public static void clear() { current = null; }
}
