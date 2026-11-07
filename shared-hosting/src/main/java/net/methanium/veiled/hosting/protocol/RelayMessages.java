package net.methanium.veiled.hosting.protocol;

public final class RelayMessages {
    public static final int CREATE = 1, CREATED = 2, LOOKUP = 3, FOUND = 4, JOIN = 5, GRANTED = 6,
        ATTACH = 7, OPEN_HOST = 8, STREAM_READY = 9, HEARTBEAT = 10, GUEST = 11, PEER_STATE = 12,
        REGENERATE = 13, CODE = 14, LOCK = 15, RESERVE = 16, ERROR = 255;
    private RelayMessages() {}
}
