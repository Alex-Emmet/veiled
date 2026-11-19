package net.methanium.veiled.game.content.role.definition;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


public record RoleScores(int complexity, int stability, int mimicry) {
    public static final int MIMICRY_NOT_APPLICABLE = -1;
    public static final RoleScores UNSCORED = new RoleScores(0, 0, MIMICRY_NOT_APPLICABLE);

    public RoleScores {
        if (complexity < 0 || complexity > 4) throw new IllegalArgumentException("Invalid complexity: " + complexity);
        if (stability < 0 || stability > 4) throw new IllegalArgumentException("Invalid stability: " + stability);
        if (mimicry < MIMICRY_NOT_APPLICABLE || mimicry > 4) {
            throw new IllegalArgumentException("Invalid mimicry: " + mimicry);
        }
    }

    public boolean stableForAuto() { return stability >= 3; }
    public boolean hasMimicryScore() { return mimicry >= 0; }
}
