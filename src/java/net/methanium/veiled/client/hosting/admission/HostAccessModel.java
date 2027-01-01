package net.methanium.veiled.client.hosting.admission;

import java.util.Locale;
import java.util.UUID;
import net.methanium.veiled.client.hosting.HostController;
import net.methanium.veiled.client.hosting.PrivateHosting;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.hosting.GuestAccess;
import net.methanium.veiled.network.view.setup.room.WaitingMode;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.hosting.HostedAdmissions;
import net.methanium.veiled.server.hosting.HostedServerContexts;
import net.minecraft.client.Minecraft;

public final class HostAccessModel {
    private final HostController host;
    private boolean deciding;
    private String result;

    public HostAccessModel(HostController host) { this.host = host; }

    /** The running host of the current room, only while this client owns it. */
    public static HostController localOwner() {
        var client = Minecraft.getInstance();
        var room = ClientRoomState.view();
        var host = PrivateHosting.host();
        if (room == null || room.mode() != WaitingMode.PRIVATE_ROOM || !room.capabilities().manageSharing()
                || host == null || host.state() != HostController.State.RUNNING || !host.ownsCurrentClientSession()) return null;
        var server = host.server();
        var context = host.context();
        if (server == null || context == null || client.player == null || client.getSingleplayerServer() != server
                || HostedServerContexts.get(server) != context || !client.player.getUUID().equals(context.owner())) return null;
        var manager = ServerRuntime.find(server);
        return manager != null && room.roomEpoch().equals(manager.roomEpoch()) ? host : null;
    }

    public HostController host() { return host; }
    public HostAdmissionPresenter.Summary summary() { return localOwner() == host ? HostAdmissionPresenter.current(host) : null; }
    public String relayStatus() {
        if (!host.relayReady()) return null;
        return switch (host.relayOperationHealth()) {
            case HEALTHY -> null;
            case RECONCILING -> "hosting.veiled.relay.reconciling";
            case REFRESH_REQUIRED, REFRESHING -> "hosting.veiled.relay.refreshing";
            case FAILED -> "hosting.veiled.relay.refresh_failed";
        };
    }
    public String result() { return result; }
    public boolean rememberingFailed() { return summary() != null && HostedAdmissions.rememberingFailed(host.server()); }

    public GuestAccess settings() { return host.context().access().get().settings(); }
    public void change(GuestAccess settings, boolean locked) {
        if (summary() != null) host.changeAccess(settings, locked);
    }

    public boolean canDecide(UUID id, boolean allow) {
        var current = summary();
        return !deciding && current != null && (!current.locked() || !allow)
            && current.requests().stream().anyMatch(request -> request.id().equals(id));
    }
    public void decide(UUID id, boolean allow) {
        if (!canDecide(id, allow)) return;
        begin(HostedAdmissions.decide(host.server(), id, !allow ? HostedAdmissions.Decision.REJECT
            : settings().rememberApproved() ? HostedAdmissions.Decision.APPROVE_AND_REMEMBER : HostedAdmissions.Decision.APPROVE_FOR_ROOM));
    }
    public void retryRemembering() {
        if (!deciding && rememberingFailed()) begin(HostedAdmissions.retryRemembering(host.server()));
    }

    private void begin(java.util.concurrent.CompletableFuture<HostedAdmissions.DecisionResult> decision) {
        deciding = true;
        result = null;
        decision.whenComplete((outcome, failure) -> Minecraft.getInstance().execute(() -> {
            deciding = false;
            if (failure != null || outcome == null) {
                result = "hosting.veiled.decision.failed";
                return;
            }
            result = switch (outcome) {
                case REJECTED, APPROVED_FOR_ROOM, REMEMBERED, REMEMBER_FAILED -> null;
                case LOCKED, EXPIRED, FORBIDDEN, TRUST_LIMIT, CAPACITY -> "hosting.veiled.decision." + outcome.name().toLowerCase(Locale.ROOT);
            };
        }));
    }
}
