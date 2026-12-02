package net.methanium.veiled.debug;

public record AuditEntry(long tick, int round, String phase, String type, String data) {}
