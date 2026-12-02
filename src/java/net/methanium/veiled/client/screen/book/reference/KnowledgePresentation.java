package net.methanium.veiled.client.screen.book.reference;

import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.minecraft.network.chat.Component;

@FunctionalInterface
public interface KnowledgePresentation {
    Component render(PlayerGameView game, KnowledgeView knowledge);
}
