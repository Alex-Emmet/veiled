package net.methanium.veiled.game.mechanics.status;

import net.methanium.veiled.game.content.core.CoreStatuses;

public final class StatusRegistry {
    public static final StatusDefinition POISONED = CoreStatuses.POISONED;

    public static final StatusDefinition WITCH_CURSE = CoreStatuses.WITCH_CURSE;
    public static final StatusDefinition VOTE_CURSE = CoreStatuses.VOTE_CURSE;
    public static final StatusDefinition ADVOCATE_PROTECTION = CoreStatuses.ADVOCATE_PROTECTION;
    public static final StatusDefinition AGITATOR_MARK = CoreStatuses.AGITATOR_MARK;

    public static void initialize() {}
}
