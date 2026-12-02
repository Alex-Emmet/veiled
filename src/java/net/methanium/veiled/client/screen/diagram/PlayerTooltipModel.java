package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.network.chat.Component;

record PlayerTooltipModel(Component playerName, Component lifeState, Component badTeamRelationship,
        List<Component> ownActions, List<PlayerTooltipSection> knowledge) {
    PlayerTooltipModel {
        ownActions = List.copyOf(ownActions);
        knowledge = List.copyOf(knowledge);
    }

    List<Component> flatten() {
        List<Component> result = new ArrayList<>();
        result.add(playerName);
        result.add(lifeState);
        if (badTeamRelationship != null) result.add(badTeamRelationship);
        result.addAll(ownActions);
        for (PlayerTooltipSection section : knowledge) {
            result.add(Component.empty());
            result.add(section.heading());
            for (Component line : section.lines()) {
                result.add(Component.literal("  ").append(line));
            }
        }
        return List.copyOf(result);
    }
}
