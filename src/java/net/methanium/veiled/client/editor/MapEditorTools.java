package net.methanium.veiled.client.editor;

import net.methanium.veiled.client.*;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.network.payload.cartography.MapEditorActionPayload;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.Level;

public final class MapEditorTools {
    private static final net.minecraft.client.KeyMapping TELEPORT = net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.registerKeyMapping(
        new net.minecraft.client.KeyMapping("key.veiled.editor_teleport", com.mojang.blaze3d.platform.InputConstants.Type.KEYBOARD,
            com.mojang.blaze3d.platform.InputConstants.UNKNOWN.getValue(), net.minecraft.client.KeyMapping.Category.register(net.methanium.veiled.Veiled.id("editor"))));

    private MapEditorTools() {}

    public static net.minecraft.network.chat.Component teleportKeyLabel() {
        return TELEPORT.getTranslatedKeyMessage();
    }
    public static boolean teleportBound() { return !TELEPORT.isUnbound(); }
    public static boolean resolveMapConflict() {
        if (!TELEPORT.isUnbound() && TELEPORT.same(VeiledKeyMappings.OPEN_MAP)) {
            TELEPORT.setKey(com.mojang.blaze3d.platform.InputConstants.UNKNOWN);
            return true;
        }
        return false;
    }

    public static void register() {
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) ->
            handleDefinitionClick(level, hand));
        net.fabricmc.fabric.api.event.player.UseItemCallback.EVENT.register((player, level, hand) ->
            handleDefinitionClick(level, hand));
        ClientTickEvents.END_CLIENT_TICK.register(MapEditorTools::tick);
    }

    static InteractionResult handleDefinitionClick(Level level, InteractionHand hand) {
        if (!level.isClientSide() || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null && minecraft.player.getMainHandItem()
                .is(net.methanium.veiled.block.VeiledBlocks.ROOM_BORDER.asItem())) return InteractionResult.PASS;
        if (!definitionModeActive(minecraft)) return InteractionResult.PASS;
        EditorTarget target = ClientMapEditorState.selectedTarget();
        if (target == null) return InteractionResult.PASS;
        send(new MapEditorAction.Place(target));
        return InteractionResult.SUCCESS;
    }

    static boolean definitionModeActive(Minecraft minecraft) {
        MapEditorView view = ClientMapEditorState.view();
        return MapEditorInteraction.consumesUse(view != null, ClientMapEditorState.pointing(),
            ClientMapEditorState.selectedTarget() != null,
            view != null && minecraft.level != null
                && minecraft.level.dimension().identifier().toString().equals(view.levelId()),
            minecraft.gui.screen() != null || minecraft.player == null);
    }

    private static void tick(Minecraft minecraft) {
        while (TELEPORT.consumeClick()) {
            EditorTarget target = ClientMapEditorState.selectedTarget();
            if (target != null && minecraft.gui.screen() == null) send(new MapEditorAction.Goto(target));
        }
    }

    public static void send(MapEditorAction action) {
        MapEditorView view = ClientMapEditorState.view();
        if (view == null || Minecraft.getInstance().player == null) return;
        ClientPlayNetworking.send(new MapEditorActionPayload(view.sessionId(), view.draftRevision(), action));
    }
}
