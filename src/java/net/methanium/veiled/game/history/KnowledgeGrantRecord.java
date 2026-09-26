package net.methanium.veiled.game.history;

import java.util.UUID;
import net.methanium.veiled.game.information.KnowledgeEntry;

public record KnowledgeGrantRecord(UUID recipient, String sourceAbilityId, KnowledgeEntry entry) {}
