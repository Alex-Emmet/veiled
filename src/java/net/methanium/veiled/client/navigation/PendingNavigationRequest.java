package net.methanium.veiled.client.navigation;

import net.methanium.veiled.client.navigation.ClientNavigationPages.Dependencies;
import net.methanium.veiled.client.navigation.ClientNavigationPages.Ready;
import net.methanium.veiled.client.navigation.ClientNavigationPlan.Rebase;
import net.methanium.veiled.infrastructure.navigation.path.GuidanceJourney.JourneyWindow;

final class PendingNavigationRequest {
    final ClientNavigationPlan plan;
    final ClientNavigationWait wait = new ClientNavigationWait();
    Dependencies dependencies = Ready.INSTANCE;
    Rebase rebase;
    JourneyWindow landing;
    boolean provisional;

    PendingNavigationRequest(ClientNavigationPlan plan) {
        this.plan = plan;
    }
}
