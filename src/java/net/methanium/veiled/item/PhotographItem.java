package net.methanium.veiled.item;

import net.methanium.veiled.network.receiver.photography.PhotographyNetworking;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;

public final class PhotographItem extends Item {
    public PhotographItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (player instanceof ServerPlayer serverPlayer) {
            PhotographyNetworking.openHeldPhotograph(serverPlayer, hand);
        }
        return InteractionResult.SUCCESS;
    }
}
