package net.methanium.veiled.server.lobby;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public final class LobbyInteractionPolicy {
    private LobbyInteractionPolicy() {}
    public static boolean permitsChange(PublicLobbyRuntime runtime, ServerLevel level, BlockPos pos, BlockState next) {
        var current = level.getBlockState(pos);
        if (current.equals(next)) return true;
        if (runtime == null || !runtime.prepared().acoustics().registeredPortal(pos) || current.getBlock() != next.getBlock()) return false;
        for (var property : current.getProperties()) {
            if (property == BlockStateProperties.OPEN || property == BlockStateProperties.POWERED) continue;
            if (!java.util.Objects.equals(current.getValue(property), next.getValue(property))) return false;
        }
        return true;
    }
}
