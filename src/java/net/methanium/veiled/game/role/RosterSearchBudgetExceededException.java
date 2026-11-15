package net.methanium.veiled.game.role;

public final class RosterSearchBudgetExceededException extends IllegalStateException {
    public RosterSearchBudgetExceededException() { super("Roster exact search exceeded its work budget."); }
}
