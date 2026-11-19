package net.methanium.veiled.hosting.protocol.lan;

import net.methanium.veiled.hosting.protocol.session.SessionDescriptor;

import java.util.UUID;

public record LanSessionPacket(SessionDescriptor descriptor,int gamePort,int probePort,UUID nonce) {}
