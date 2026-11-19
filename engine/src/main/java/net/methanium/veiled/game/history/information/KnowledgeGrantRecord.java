package net.methanium.veiled.game.history.information;

import net.methanium.veiled.game.knowledge.information.delivery.*;

import java.util.UUID;
import net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry;

public record KnowledgeGrantRecord(UUID recipient, String sourceAbilityId, KnowledgeEntry entry) implements net.methanium.veiled.game.history.HistoryFact {}
