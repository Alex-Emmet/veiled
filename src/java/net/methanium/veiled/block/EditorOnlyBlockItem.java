package net.methanium.veiled.block;

import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;

public final class EditorOnlyBlockItem extends BlockItem {
    public EditorOnlyBlockItem(Block block, Properties properties) { super(block, properties); }

    @Override
    public InteractionResult place(BlockPlaceContext context) {
        if (!context.getLevel().isClientSide()) {
            if (!(context.getPlayer() instanceof ServerPlayer player)) return InteractionResult.FAIL;
            var manager = ServerRuntime.find(player.level().getServer());
            if (manager == null || !manager.worldAccess().canModifyEditorWorld(player)) return InteractionResult.FAIL;
        }
        return super.place(context);
    }
}
