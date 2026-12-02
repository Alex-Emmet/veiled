package net.methanium.veiled.game.content.role.setup;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;

@FunctionalInterface
public interface RoleSetupHook {
    void initialSetup(GameSession session, GamePlayer player, RoleInstance role);

    default void onTransformInto(GameSession session, GamePlayer player, RoleInstance role) {}
}
