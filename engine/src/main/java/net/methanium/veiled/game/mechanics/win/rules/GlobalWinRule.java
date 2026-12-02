package net.methanium.veiled.game.mechanics.win.rules;

import net.methanium.veiled.game.mechanics.win.model.*;

import net.methanium.veiled.game.session.state.*;

import java.util.function.Predicate;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.content.role.definition.Team;

public record GlobalWinRule(String id, String descriptionTranslationKey, WinPriority priority,
        Team winningTeam, Predicate<GameSession> predicate) {}
