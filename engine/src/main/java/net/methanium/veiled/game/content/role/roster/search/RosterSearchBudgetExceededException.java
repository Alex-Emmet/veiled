package net.methanium.veiled.game.content.role.roster.search;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


public final class RosterSearchBudgetExceededException extends IllegalStateException {
    public RosterSearchBudgetExceededException() { super("Roster exact search exceeded its work budget."); }
}
