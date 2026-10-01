package net.methanium.veiled.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

public final class MapEditorTools {
    private static boolean using;
    private static final net.minecraft.client.KeyMapping TELEPORT = net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.registerKeyMapping(
        new net.minecraft.client.KeyMapping("key.veiled.editor_teleport", com.mojang.blaze3d.platform.InputConstants.Type.KEYBOARD,
            com.mojang.blaze3d.platform.InputConstants.KEY_G, net.minecraft.client.KeyMapping.Category.register(net.methanium.veiled.Veiled.id("editor"))));

    private MapEditorTools() {}

    public static void register() {
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            var view = ClientMapEditorState.view();
            return level.isClientSide() && view != null && !view.selectedMarker().isEmpty()
                ? net.minecraft.world.InteractionResult.SUCCESS : net.minecraft.world.InteractionResult.PASS;
        });
        net.fabricmc.fabric.api.event.player.UseItemCallback.EVENT.register((player, level, hand) -> {
            var view = ClientMapEditorState.view();
            return level.isClientSide() && view != null && !view.selectedMarker().isEmpty()
                ? net.minecraft.world.InteractionResult.SUCCESS : net.minecraft.world.InteractionResult.PASS;
        });
        ClientTickEvents.END_CLIENT_TICK.register(minecraft -> {
            boolean pressed = minecraft.options.keyUse.isDown();
            var view = ClientMapEditorState.view();
            if (pressed && !using && minecraft.gui.screen() == null && view != null && minecraft.player != null
                    && !view.selectedMarker().isEmpty() && minecraft.level != null
                    && minecraft.level.dimension().identifier().toString().equals(view.levelId())) {
                minecraft.player.connection.sendCommand("veiled map edit place");
            }
            using = pressed;
            while (TELEPORT.consumeClick()) {
                if (view == null || minecraft.player == null || view.selectedMarker().isEmpty()) continue;
                String path = view.selectedMarker();
                String marker;
                if (path.equals("daySpawn")) marker = "day";
                else if (path.equals("meetingArea")) marker = "meeting";
                else {
                    int index = Integer.parseInt(path.substring(path.indexOf('[') + 1, path.indexOf(']')));
                    marker = (path.startsWith("executionPositions") ? "execution" : path.endsWith(".house") ? "house" : "seat") + " " + index;
                }
                minecraft.player.connection.sendCommand("veiled map edit goto " + marker);
            }
        });
    }
}
