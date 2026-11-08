package net.methanium.veiled.hosting.protocol;

import java.util.UUID;

public record LanSessionPacket(SessionDescriptor descriptor,int gamePort,int probePort,UUID nonce) {}
