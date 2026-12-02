package net.methanium.veiled.server.connection.network;

public sealed interface AdmissionDecision {
    record Admitted() implements AdmissionDecision {}
    record Deferred(int retryAfterTicks) implements AdmissionDecision {}
    record ObsoleteConnection() implements AdmissionDecision {}
}
