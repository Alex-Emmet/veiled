package net.methanium.veiled.debug.client;

/** Fixed identifiers only. Never derive these from a packet, log message, or player input. */
public enum DiagnosticFailurePoint {
    CLIENT_CRASH,
    UI_OPEN,
    HOST_PREPARATION,
    MAP_CATALOGUE_LOOKUP,
    HOSTED_MAP_OPERATION,
    VOICE_SOLVER,
    NAVIGATION_SEARCH,
    NAVIGATION_ARTIFACT,
    PHOTO_READBACK_SUBMIT,
    PHOTO_READBACK_PROCESS,
    PHOTO_ENCODE,
    PHOTO_UPLOAD,
    PHOTO_VIEWER,
    RECAP_TRANSFER,
    RECAP_DECODE
}
