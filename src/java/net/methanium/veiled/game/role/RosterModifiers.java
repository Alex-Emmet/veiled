package net.methanium.veiled.game.role;

public final class RosterModifiers {
    private RosterModifiers() {}

    public static final int GODFATHER_BURDENER_DELTA = 1;

    public static final RosterModifier NONE = new RosterModifier() {
        @Override
        public RosterCounts modify(RosterCounts current) {
            return current;
        }

        @Override
        public boolean changesRoster() {
            return false;
        }
    };

    public static final RosterModifier EXTRA_VILLAGER = counts -> new RosterCounts(
        counts.villagers() + 1,
        counts.burdeners() - 1,
        counts.accomplices(),
        counts.instigators());

    public static final RosterModifier BARON = counts -> new RosterCounts(
        counts.villagers() - 2,
        counts.burdeners() + 2,
        counts.accomplices(),
        counts.instigators());

    public static final RosterModifier EXTRA_BURDENER = counts -> new RosterCounts(
        counts.villagers() - GODFATHER_BURDENER_DELTA,
        counts.burdeners() + GODFATHER_BURDENER_DELTA,
        counts.accomplices(),
        counts.instigators());
    public static final RosterModifier GODFATHER = EXTRA_BURDENER;
}
