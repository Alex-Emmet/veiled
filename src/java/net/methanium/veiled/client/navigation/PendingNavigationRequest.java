package net.methanium.veiled.client.navigation;

import net.methanium.veiled.client.navigation.ClientNavigationPages.Dependencies;
import net.methanium.veiled.client.navigation.ClientNavigationPages.Ready;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Rebase;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;

final class PendingNavigationRequest {
    final ClientNavigationPlan plan;
    final ClientNavigationWait wait = new ClientNavigationWait();
    Dependencies dependencies = Ready.INSTANCE;
    Rebase rebase;
    RouteWindow landing;

    PendingNavigationRequest(ClientNavigationPlan plan) {
        this.plan = plan;
    }
}
