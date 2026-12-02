package net.methanium.veiled.infrastructure.voice;

public record VoiceRoutingMetrics(
    boolean pluginRegistered,
    long entityProximityEvents,
    long locationalProximityEvents,
    long staticProximityEvents,
    long proximityAllowed,
    long proximityCancelled,
    long bypassCancelled,
    long unknownMatchSourceCancelled,
    String lastUnknownMatchSource
) {}
