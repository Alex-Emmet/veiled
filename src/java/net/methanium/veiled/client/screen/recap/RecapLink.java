package net.methanium.veiled.client.screen.recap;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;

public sealed interface RecapLink {
    record Role(String roleId) implements RecapLink {}
    record Team(net.methanium.veiled.game.content.role.definition.Team value) implements RecapLink {}
    record Archetype(RoleArchetype value) implements RecapLink {}
    record Term(String termId) implements RecapLink {}
}
