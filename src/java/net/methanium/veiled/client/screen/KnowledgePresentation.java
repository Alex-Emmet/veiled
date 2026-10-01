package net.methanium.veiled.client.screen;

import net.methanium.veiled.network.view.KnowledgeView;
import net.methanium.veiled.network.view.PlayerGameView;
import net.minecraft.network.chat.Component;

@FunctionalInterface
public interface KnowledgePresentation {
    Component render(PlayerGameView game, KnowledgeView knowledge);
}
