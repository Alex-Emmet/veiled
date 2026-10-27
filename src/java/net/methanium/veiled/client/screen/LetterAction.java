package net.methanium.veiled.client.screen;

import java.util.List;
import net.methanium.veiled.game.information.GrimoireEntry;

sealed interface LetterAction permits LetterAction.OpenRole, LetterAction.OpenTerm, LetterAction.OpenGrimoire {
    record OpenRole(String roleId) implements LetterAction {}
    record OpenTerm(String termId) implements LetterAction {}
    record OpenGrimoire(List<GrimoireEntry> entries) implements LetterAction {
        public OpenGrimoire { entries = List.copyOf(entries); }
    }
}
