package net.methanium.veiled.block;

import net.minecraft.world.level.block.Block;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.methanium.veiled.server.ServerRuntime;

public final class RoomBorderBlock extends Block {
    public RoomBorderBlock(Properties properties) { super(properties); }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!(placer instanceof ServerPlayer player) || player.isShiftKeyDown()) return;
        var manager = ServerRuntime.find(player.level().getServer());
        if (manager == null || !manager.mapAdmin().hasActiveSession(player.getUUID())) return;
        // Sneak to place a single cell for horizontal or custom-shaped boundaries.
        var above = pos.above();
        if (level.getBlockState(above).canBeReplaced()) level.setBlockAndUpdate(above, defaultBlockState());
    }
}
