package net.methanium.veiled.client.screen.inventory;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;

final class HotbarRenderer {
    private static final Identifier HOTBAR = Identifier.fromNamespaceAndPath("veiled", "hud/hotbar");
    private static final Identifier HOTBAR_SELECTION = Identifier.fromNamespaceAndPath("minecraft", "hud/hotbar_selection");
    private static final Identifier OFFHAND_LEFT = Identifier.fromNamespaceAndPath("veiled", "hud/hotbar_offhand_left");
    private static final Identifier OFFHAND_RIGHT = Identifier.fromNamespaceAndPath("veiled", "hud/hotbar_offhand_right");
    private static final Identifier ARMOR = Identifier.fromNamespaceAndPath("veiled", "hud/armor");

    private HotbarRenderer() {}

    public static void extract(GuiGraphicsExtractor graphics, Player player, int x, int y) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, HOTBAR, x, y, HotbarLayout.WIDTH, HotbarLayout.HEIGHT);
        graphics.blitSprite(
            RenderPipelines.GUI_TEXTURED,
            HOTBAR_SELECTION,
            x - 1 + player.getInventory().getSelectedSlot() * HotbarLayout.SLOT_SIZE,
            y - 1,
            24,
            23
        );

        var mainArm = player.getMainArm();
        graphics.blitSprite(
            RenderPipelines.GUI_TEXTURED,
            HotbarLayout.offhandOnLeft(mainArm) ? OFFHAND_LEFT : OFFHAND_RIGHT,
            x + HotbarLayout.offhandFrameX(mainArm),
            y + HotbarLayout.offhandFrameY(),
            HotbarLayout.OFFHAND_FRAME_WIDTH,
            HotbarLayout.OFFHAND_FRAME_HEIGHT
        );
        graphics.blitSprite(
            RenderPipelines.GUI_TEXTURED,
            ARMOR,
            x + HotbarLayout.armorFrameX(mainArm),
            y + HotbarLayout.armorFrameY(),
            HotbarLayout.ARMOR_FRAME_WIDTH,
            HotbarLayout.ARMOR_FRAME_HEIGHT
        );
    }
}
