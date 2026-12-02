package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import net.methanium.veiled.client.hosting.HostInvitePanel;

record RoomLayout(UiRect header, UiRect navigation, UiRect utilities, UiRect body, UiRect status, UiRect actions, UiRect voice) {
    static RoomLayout measure(int width, int height) { return measure(width, height, false); }
    static RoomLayout measure(int width, int height, boolean hostControls) { return measure(width, height, hostControls, 1, true); }
    static RoomLayout measure(int width, int height, boolean hostControls, int utilityRows, boolean matchActions) {
        return measure(width, height, hostControls, utilityRows, matchActions, 0);
    }
    static RoomLayout measure(int width, int height, boolean hostControls, int utilityRows, boolean matchActions, int railWidth) {
        int w = Math.max(0, width), h = Math.max(0, height);
        int headerBottom = Math.min(h, HostInvitePanel.COMPACT_HEIGHT + 16 + (hostControls ? 24 : 0));
        int navBottom = Math.min(h, headerBottom + (railWidth == 0 ? 24 : 0));
        int utilityBottom = Math.min(h, navBottom + utilityRows * 24);
        int voiceTop = Math.max(utilityBottom, h - 24);
        int actionsTop = Math.max(utilityBottom, voiceTop - (matchActions ? 24 : 0));
        int statusTop = Math.max(utilityBottom, actionsTop - 16);
        var navigation = railWidth == 0 ? new UiRect(0, headerBottom, w, navBottom)
            : new UiRect(0, utilityBottom, railWidth, statusTop);
        return new RoomLayout(new UiRect(0, 0, w, headerBottom), navigation,
            new UiRect(0, navBottom, w, utilityBottom), new UiRect(railWidth, utilityBottom, w, statusTop), new UiRect(0, statusTop, w, actionsTop),
            new UiRect(0, actionsTop, w, voiceTop), new UiRect(0, voiceTop, w, h));
    }
}
