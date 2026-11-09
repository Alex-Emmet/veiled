package net.methanium.veiled.relay;

import java.util.concurrent.CompletionStage;

interface ManagedService extends AutoCloseable {
    CompletionStage<Void> termination();
    boolean ready();
    @Override void close();
}
