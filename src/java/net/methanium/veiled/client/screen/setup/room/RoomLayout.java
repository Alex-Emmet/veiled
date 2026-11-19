package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import net.methanium.veiled.client.hosting.HostInvitePanel;

record RoomLayout(UiRect header, UiRect navigation, UiRect body, UiRect status, UiRect actions, UiRect voice) {
    static RoomLayout measure(int width, int height) { return measure(width, height, false); }
    static RoomLayout measure(int width, int height, boolean hostControls) {
        int w = Math.max(0, width), h = Math.max(0, height);
        int headerBottom = Math.min(h, HostInvitePanel.COMPACT_HEIGHT + 16 + (hostControls ? 24 : 0));
        int navBottom = Math.min(h, headerBottom + 24);
        int voiceTop = Math.max(navBottom, h - 24);
        int actionsTop = Math.max(navBottom, voiceTop - 24);
        int statusTop = Math.max(navBottom, actionsTop - 16);
        return new RoomLayout(new UiRect(0, 0, w, headerBottom), new UiRect(0, headerBottom, w, navBottom),
            new UiRect(0, navBottom, w, statusTop), new UiRect(0, statusTop, w, actionsTop),
            new UiRect(0, actionsTop, w, voiceTop), new UiRect(0, voiceTop, w, h));
    }
}
