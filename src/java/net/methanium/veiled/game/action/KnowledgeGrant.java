package net.methanium.veiled.game.action;

import java.util.UUID;

import net.methanium.veiled.game.information.KnowledgeEntry;

public record KnowledgeGrant(UUID recipient, KnowledgeEntry entry) {}
