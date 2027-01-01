package net.methanium.veiled.server.hosting;

import net.methanium.veiled.hosting.GuestAccess;

public record HostedAccess(long revision, GuestAccess settings, boolean saved) {}
