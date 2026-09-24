package net.methanium.veiled.game.information;

import java.util.Objects;

public record GrimoireMark(GrimoireMarkType type, String detailId) {
    public GrimoireMark {
        Objects.requireNonNull(type);
    }

    public static GrimoireMark status(String statusId) {
        return new GrimoireMark(GrimoireMarkType.STATUS, statusId);
    }

    public static GrimoireMark protectedPlayer() {
        return new GrimoireMark(GrimoireMarkType.PROTECTED, null);
    }

    public static GrimoireMark murderTarget() {
        return new GrimoireMark(GrimoireMarkType.MURDER_TARGET, null);
    }
}
