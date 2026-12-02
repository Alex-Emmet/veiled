package net.methanium.veiled.hosting.protocol.relay;

public final class RelayMessages {
    public static final int CREATE = 1, CREATED = 2, LOOKUP = 3, FOUND = 4, JOIN = 5, GRANTED = 6,
        ATTACH = 7, OPEN_HOST = 8, STREAM_READY = 9, HEARTBEAT = 10, GUEST = 11, PEER_STATE = 12,
        REGENERATE = 13, CODE = 14, LOCK = 15, RESERVE = 16, HOST = 17,
        CONTROL_REQUEST = 18, CONTROL_RESPONSE = 19, REJECT = 20, LOCKED = 21,
        UPDATE_ROOM_MAP = 22, ROOM_MAP_UPDATED = 23, REFRESH_CONTROL = 24, CONTROL_REFRESHED = 25;
    private RelayMessages() {}
}
