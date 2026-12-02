package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import java.util.List;

import net.minecraft.network.chat.Component;

record PlayerTooltipSection(Component heading, List<Component> lines) {
    PlayerTooltipSection {
        lines = List.copyOf(lines);
    }
}
