package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.hotbar.HotbarActionResolver;
import net.minecraft.client.Minecraft;

final class HotbarRenderer {
    private static final Identifier HOTBAR = Identifier.fromNamespaceAndPath("veiled", "hud/hotbar");
    private static final Identifier HOTBAR_SELECTION = Identifier.fromNamespaceAndPath("minecraft", "hud/hotbar_selection");
    private static final Identifier OFFHAND_LEFT = Identifier.fromNamespaceAndPath("veiled", "hud/hotbar_offhand_left");
    private static final Identifier OFFHAND_RIGHT = Identifier.fromNamespaceAndPath("veiled", "hud/hotbar_offhand_right");

    private HotbarRenderer() {}

    static void extract(GuiGraphicsExtractor graphics, Player player, int x, int y) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, HOTBAR, x, y, HotbarLayout.WIDTH, HotbarLayout.HEIGHT);
        graphics.blitSprite(
            RenderPipelines.GUI_TEXTURED,
            HOTBAR_SELECTION,
            x - 1 + player.getInventory().getSelectedSlot() * HotbarLayout.SLOT_SIZE,
            y - 1,
            24,
            23
        );

        var view = ClientGameState.view();
        if (view != null) {
            var font = Minecraft.getInstance().font;
            for (var binding : HotbarActionResolver.resolve(view)) {
                String label = binding.action() instanceof net.methanium.veiled.client.hotbar.HotbarAction.ToggleHand
                    ? "H" : binding.label().substring(0, Math.min(2, binding.label().length())).toUpperCase();
                int slotX = x + HotbarLayout.hotbarSlotX(binding.slot());
                int slotY = y + HotbarLayout.hotbarSlotY();
                graphics.text(font, label, slotX + 6, slotY + 6, 0xFFFFFFFF, true);
            }
        }

        var mainArm = player.getMainArm();
        graphics.blitSprite(
            RenderPipelines.GUI_TEXTURED,
            HotbarLayout.offhandOnLeft(mainArm) ? OFFHAND_LEFT : OFFHAND_RIGHT,
            x + HotbarLayout.offhandFrameX(mainArm),
            y + HotbarLayout.offhandFrameY(),
            HotbarLayout.OFFHAND_FRAME_WIDTH,
            HotbarLayout.OFFHAND_FRAME_HEIGHT
        );
    }
}
