package net.methanium.veiled.network.view.gameplay.publicview;

import java.util.Set;
import net.methanium.veiled.game.knowledge.presentation.RuleConcept;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


public record RolePublicView(
    String id,
    String name,
    String timing,
    String ability,
    String afterDeath,
    String team,
    String archetype,
    int complexity,
    int stability,
    int mimicry,
    Set<RuleConcept> concepts
) {
    public RolePublicView { concepts = Set.copyOf(concepts); }

    public RolePublicView(String id, String name, String timing, String ability, String afterDeath, String team,
            String archetype, int complexity, int stability, int mimicry) {
        this(id, name, timing, ability, afterDeath, team, archetype, complexity, stability, mimicry, Set.of());
    }
}
