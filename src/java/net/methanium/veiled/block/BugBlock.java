package net.methanium.veiled.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class BugBlock extends Block {
    private static final VoxelShape FLOOR = box(5, 0, 5, 11, 2, 11);
    private static final VoxelShape CEILING = box(5, 14, 5, 11, 16, 11);
    private static final VoxelShape NORTH_WALL = box(5, 5, 0, 11, 11, 2);
    private static final VoxelShape SOUTH_WALL = box(5, 5, 14, 11, 11, 16);
    private static final VoxelShape WEST_WALL = box(0, 5, 5, 2, 11, 11);
    private static final VoxelShape EAST_WALL = box(14, 5, 5, 16, 11, 11);

    public BugBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(BlockStateProperties.FACING, Direction.UP));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BlockStateProperties.FACING);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return switch (state.getValue(BlockStateProperties.FACING)) {
            case UP -> FLOOR;
            case DOWN -> CEILING;
            case NORTH -> SOUTH_WALL;
            case SOUTH -> NORTH_WALL;
            case WEST -> EAST_WALL;
            case EAST -> WEST_WALL;
        };
    }
}
