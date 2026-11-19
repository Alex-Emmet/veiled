package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import net.minecraft.network.chat.Component;

final class DiagramMarkerText {
    private DiagramMarkerText() {}

    static Component description(DiagramMarker marker) {
        String key = switch (marker.type()) {
            case GENERIC -> "action";
            case KILL -> "kill";
            case PROTECT -> "protect";
            case POISON -> "poison";
            case CURSE -> "curse";
            case INVESTIGATE -> "investigate";
            case GUESS -> "guess";
            case PICK_MASTER -> "master";
            case NOMINATION_CANDIDATE -> "candidate";
            case NOMINATED -> "nominated";
            case MOONCHILD_CHOICE -> "moonchild";
            case KLUTZ_CHOICE -> "klutz";
            case CARTOGRAPHER_FIRST -> "cartographer_first";
            case CARTOGRAPHER_SECOND -> "cartographer_second";
            case CARTOGRAPHER_TARGET -> "cartographer_target";
            case HARBINGER_MARK -> "harbinger";
        };
        return Component.translatable("tooltip.veiled.marker.source." + switch (marker.source()) {
            case PUBLIC_NOMINATION -> "public";
            case ACTIVE_SELECTION -> "selected";
            case HOVER_PREVIEW -> "preview";
            case PUBLIC_ACTION -> "public";
            case HISTORIC_ACTION -> "historic";
        }, Component.translatable("tooltip.veiled.marker." + key));
    }
}
