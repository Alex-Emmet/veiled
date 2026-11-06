package net.methanium.veiled.client.item;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4f;

public final class GroundItemPromptRenderer {
    private GroundItemPromptRenderer() {}

    public static void register() { LevelRenderEvents.COLLECT_SUBMITS.register(GroundItemPromptRenderer::render); }

    private static void render(LevelRenderContext context) {
        Minecraft client = Minecraft.getInstance();
        var target = GroundItemTargeting.currentTarget();
        if (target == null || client.player == null || client.gui.screen() != null) return;
        var camera = context.levelState().cameraRenderState;
        if (camera == null || camera.pos == null) return;
        boolean emptySlot = client.player.getMainHandItem().isEmpty();
        Component action = Component.translatable(emptySlot
            ? "hud.veiled.item.pickup" : "hud.veiled.item.exchange");
        Component prompt = Component.literal("[")
            .append(client.options.keyDrop.getTranslatedKeyMessage())
            .append("] ").append(action);
        var pose = context.poseStack();
        pose.pushPose();
        try {
            pose.translate(target.labelPosition().x - camera.pos.x(), target.labelPosition().y - camera.pos.y(),
                target.labelPosition().z - camera.pos.z());
            pose.mulPose(new Matrix4f().rotation(camera.orientation));
            pose.scale(0.018F, -0.018F, 0.018F);
            var text = prompt.getVisualOrderText();
            context.submitNodeCollector().submitText(pose, -client.font.width(text) / 2.0F, 0.0F, text, false,
                Font.DisplayMode.POLYGON_OFFSET, 0xF000F0, 0xFFFFFFFF, 0x50000000, 0);
        } finally {
            pose.popPose();
        }
    }
}
