package net.methanium.veiled.game.mechanics.action.effect.knowledge;

import net.methanium.veiled.game.knowledge.information.delivery.*;

import java.util.UUID;

import net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry;

public record KnowledgeGrant(UUID recipient, KnowledgeEntry entry) {}
