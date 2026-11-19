package net.methanium.veiled.game.content.role.roster.model;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.function.Predicate;

/** Match-specific conditions that make an otherwise valid roster unusable. */
public final class RosterSamplingRules {
    private final Predicate<RoleRoster> predicate;
    private final String cacheKey;

    public RosterSamplingRules(Predicate<RoleRoster> predicate) {
        this(predicate, predicate == null ? "unrestricted" : "");
    }

    public RosterSamplingRules(Predicate<RoleRoster> predicate, String cacheKey) {
        this.predicate = predicate == null ? roster -> true : predicate;
        this.cacheKey = cacheKey == null ? "" : cacheKey;
    }

    public boolean accepts(RoleRoster roster) { return predicate.test(roster); }
    public String cacheKey() { return cacheKey; }

    public static RosterSamplingRules unrestricted() { return new RosterSamplingRules(null); }
}
