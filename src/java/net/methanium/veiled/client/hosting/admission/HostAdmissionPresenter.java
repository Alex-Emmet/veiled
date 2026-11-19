package net.methanium.veiled.client.hosting.admission;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.client.hosting.HostController;
import net.methanium.veiled.client.hosting.PrivateHosting;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.server.hosting.HostedAdmissions;
import net.minecraft.client.Minecraft;

public final class HostAdmissionPresenter {
    public record Summary(UUID roomEpoch, ClientRoomSession.Token session, List<HostedAdmissions.Pending> requests, boolean locked) {
        public Summary { requests = List.copyOf(requests); }
    }
    private static HostController owner;
    private static net.minecraft.client.server.IntegratedServer server;
    private static Summary summary;
    private HostAdmissionPresenter() {}

    public static void tick() {
        var host = PrivateHosting.host();
        var room = ClientRoomState.view();
        var current = Minecraft.getInstance().getSingleplayerServer();
        if (host == null || host.state() != HostController.State.RUNNING || !host.ownsCurrentClientSession()
                || host.server() == null || host.server() != current || room == null || !room.capabilities().manageSharing()) {
            owner = null; server = null; summary = null; return;
        }
        owner = host; server = current;
        summary = new Summary(room.roomEpoch(), ClientRoomSession.token(), HostedAdmissions.pending(current), host.locked());
    }
    public static Summary current(HostController expected) {
        var room = ClientRoomState.view();
        return expected != null && expected == owner && expected.state() == HostController.State.RUNNING
            && expected.server() == server && Minecraft.getInstance().getSingleplayerServer() == server && expected.ownsCurrentClientSession()
            && room != null && room.capabilities().manageSharing() && summary != null
            && summary.session().equals(ClientRoomSession.token()) && summary.roomEpoch().equals(room.roomEpoch()) ? summary : null;
    }
}
