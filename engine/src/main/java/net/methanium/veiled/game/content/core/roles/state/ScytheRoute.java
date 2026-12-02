package net.methanium.veiled.game.content.core.roles.state;

import java.util.UUID;
import net.methanium.veiled.game.mechanics.ability.target.SeatDirection;

public record ScytheRoute(UUID cursor, SeatDirection direction) {}
