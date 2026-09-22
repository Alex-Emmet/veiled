package net.methanium.veiled.game.win;

import java.util.function.Predicate;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.role.Team;

public record GlobalWinRule(String id, String descriptionTranslationKey, WinPriority priority,
        Team winningTeam, Predicate<GameSession> predicate) {}
