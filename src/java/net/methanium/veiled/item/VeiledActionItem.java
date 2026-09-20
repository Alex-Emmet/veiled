package net.methanium.veiled.item;

import net.methanium.veiled.network.payload.OpenGameScreenPayload;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

public final class VeiledActionItem extends Item {
    public enum Action { MENU, HAND, READY }

    private final Action action;

    public VeiledActionItem(Action action, Item.Properties properties) {
        super(properties);
        this.action = action;
    }

    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (level.isClientSide()) return InteractionResult.SUCCESS;
        if (player instanceof ServerPlayer serverPlayer) {
            var manager = ServerRuntime.get(serverPlayer.level().getServer());
            switch (action) {
                case MENU -> ServerPlayNetworking.send(serverPlayer, new OpenGameScreenPayload());
                case HAND -> manager.toggleHand(serverPlayer.getUUID());
                case READY -> manager.ready(serverPlayer.getUUID());
            }
        }
        return InteractionResult.SUCCESS_SERVER;
    }
}
