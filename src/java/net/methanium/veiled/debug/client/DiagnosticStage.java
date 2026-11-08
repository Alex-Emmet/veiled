package net.methanium.veiled.debug.client;

/** Fixed operation names keep diagnostic spans free of gameplay or user content. */
public enum DiagnosticStage {
    CLIENT_TICK,
    VOICE_TICK,
    VOICE_CHUNK_INVALIDATION,
    VOICE_CAPTURE,
    VOICE_FINALIZE,
    NAVIGATION_OBSTACLES,
    MAP_TEXTURE_MAINTENANCE,
    PHOTO_PREPARE
}
