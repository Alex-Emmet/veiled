package net.methanium.veiled.infrastructure.navigation.search;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

public interface NavigationPlanWork {
    Runnable retainWork();
    long retainedUnits();
    CompletableFuture<Void> retire(Executor disposal);
}
