package net.methanium.veiled.game.knowledge.information.grimoire;

import java.util.Objects;

public record GrimoireMark(GrimoireMarkType type, String detailId) {
    public GrimoireMark {
        Objects.requireNonNull(type);
        if ((type == GrimoireMarkType.STATUS || type == GrimoireMarkType.BADGE) && detailId == null) {
            throw new IllegalArgumentException(type + " Grimoire mark requires detailId");
        }
        if (type != GrimoireMarkType.STATUS && type != GrimoireMarkType.BADGE && detailId != null) {
            throw new IllegalArgumentException(type + " Grimoire mark must not have detailId");
        }
    }

    public static GrimoireMark status(String statusId) {
        return new GrimoireMark(GrimoireMarkType.STATUS, statusId);
    }

    public static GrimoireMark badge(String badgeId) {
        return new GrimoireMark(GrimoireMarkType.BADGE, badgeId);
    }

    public static GrimoireMark protectedPlayer() {
        return new GrimoireMark(GrimoireMarkType.PROTECTED, null);
    }

    public static GrimoireMark murderTarget() {
        return new GrimoireMark(GrimoireMarkType.MURDER_TARGET, null);
    }
}
