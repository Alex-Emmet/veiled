package net.methanium.veiled.game.participant.admin;

import java.util.Objects;

public record AdminResult(Code code, boolean changed, String detail) {
    public enum Code { APPLIED, UNCHANGED, STALE, LOCKED, INVALID, UNAVAILABLE, FAILED, AMBIGUOUS, PENDING }

    public AdminResult {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(detail, "detail");
    }

    public static AdminResult applied(String detail) { return new AdminResult(Code.APPLIED, true, detail); }
    public static AdminResult unchanged(String detail) { return new AdminResult(Code.UNCHANGED, false, detail); }
    public static AdminResult rejected(Code code, String detail) {
        if (code == Code.APPLIED || code == Code.UNCHANGED) throw new IllegalArgumentException("Use the matching factory");
        return new AdminResult(code, false, detail);
    }
}
