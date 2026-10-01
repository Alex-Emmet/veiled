package net.methanium.veiled.game.death;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleInstance;

public record LethalReplacementContext(GameSession session, GamePlayer owner, RoleInstance role) {}
