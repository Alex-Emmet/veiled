package net.methanium.veiled.game.content.role.roster.model;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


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

    public static final RosterModifier EXTRA_VILLAGER = additive(1, -1, 0, 0);

    public static final RosterModifier BARON = additive(-2, 2, 0, 0);

    public static final RosterModifier EXTRA_BURDENER = additive(-GODFATHER_BURDENER_DELTA, GODFATHER_BURDENER_DELTA, 0, 0);
    public static final RosterModifier GODFATHER = EXTRA_BURDENER;

    private static RosterModifier additive(int villagers, int burdeners, int accomplices, int instigators) {
        var delta = new RosterCounts(villagers, burdeners, accomplices, instigators);
        var knownDelta = java.util.Optional.of(delta);
        return new RosterModifier() {
            @Override public RosterCounts modify(RosterCounts counts) {
                return new RosterCounts(counts.villagers() + villagers, counts.burdeners() + burdeners,
                    counts.accomplices() + accomplices, counts.instigators() + instigators, counts.neutrals());
            }
            @Override public java.util.Optional<RosterCounts> countDelta() { return knownDelta; }
        };
    }
}
