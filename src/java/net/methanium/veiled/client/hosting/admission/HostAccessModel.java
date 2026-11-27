package net.methanium.veiled.client.hosting.admission;

import java.util.Locale;
import java.util.UUID;
import net.methanium.veiled.client.hosting.HostController;
import net.methanium.veiled.client.hosting.HostInvitePanel;
import net.methanium.veiled.server.hosting.HostedAdmissions;
import net.minecraft.client.Minecraft;

public final class HostAccessModel {
    private final HostController host;
    private final Runnable changed;
    private boolean disposed, deciding;
    private long generation;
    private String result;

    public HostAccessModel(HostController host, Runnable changed) {
        this.host = host;
        this.changed = changed;
    }
    public HostController host() { return host; }
    public HostAdmissionPresenter.Summary summary() { return disposed || !HostInvitePanel.isLocalOwner(host) ? null : HostAdmissionPresenter.current(host); }
    public boolean relayControlsAvailable() { return host.relayControlsAvailable(); }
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
    public boolean deciding() { return deciding; }
    public boolean rememberingFailed() { return summary() != null && HostedAdmissions.rememberingFailed(host.server()); }
    public boolean canDecide(UUID id, HostedAdmissions.Decision decision) {
        var current = summary();
        return !deciding && current != null && (!current.locked() || decision == HostedAdmissions.Decision.REJECT)
            && current.requests().stream().anyMatch(request -> request.id().equals(id));
    }
    public void decide(UUID id, HostedAdmissions.Decision decision) {
        if (canDecide(id, decision)) begin(() -> HostedAdmissions.decide(host.server(), id, decision));
    }

    public void retryRemembering() {
        if (!deciding && rememberingFailed()) begin(() -> HostedAdmissions.retryRemembering(host.server()));
    }

    private void begin(java.util.function.Supplier<java.util.concurrent.CompletableFuture<HostedAdmissions.DecisionResult>> action) {
        var current = summary();
        if (current == null) return;
        long expected = generation;
        deciding = true;
        result = "hosting.veiled.decision_pending";
        changed.run();
        action.get().whenComplete((outcome, failure) ->
            Minecraft.getInstance().execute(() -> finish(current, expected, outcome, failure)));
    }

    private void finish(HostAdmissionPresenter.Summary expected, long expectedGeneration,
                        HostedAdmissions.DecisionResult outcome, Throwable failure) {
        var current = summary();
        if (current == null || generation != expectedGeneration || !expected.session().equals(current.session())
                || !expected.roomEpoch().equals(current.roomEpoch())) return;
        deciding = false;
        result = failure != null || outcome == null ? "hosting.veiled.admission_failed"
            : "hosting.veiled.decision." + outcome.name().toLowerCase(Locale.ROOT);
        changed.run();
    }
    public void lock() {
        var current = summary();
        if (current != null) host.lock(!current.locked());
    }
    public void regenerate() {
        if (summary() == null) return;
        if (host.internetDisconnected() && host.canReconnect()) host.reconnectInternetSharing();
        else if (host.canRegenerate()) host.regenerate();
    }
    public void dispose() { disposed = true; generation++; }
}
