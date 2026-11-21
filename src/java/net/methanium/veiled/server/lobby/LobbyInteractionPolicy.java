package net.methanium.veiled.server.lobby;

import net.methanium.veiled.server.GameManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public final class LobbyInteractionPolicy {
    public enum Action { USE_BLOCK, USE_ITEM, USE_ENTITY, ATTACK_ENTITY, PICK_UP_ITEM, DROP_ITEM, OPEN_CONTAINER }
    public enum Decision { ALLOW, DENY, DELEGATE }

    private LobbyInteractionPolicy() {}

    public static Decision decide(GameManager manager, ServerPlayer player, Action action, BlockPos block) {
        var access = manager.lobbyAccess();
        if (!access.isLobbyLevel(player.level())) return Decision.DELEGATE;
        var runtime = access.lobbyRuntime(player.level());
        if (runtime != null && runtime.contains(player) && action == Action.USE_BLOCK && block != null
                && runtime.prepared().acoustics().registeredPortal(block)) return Decision.ALLOW;
        return Decision.DENY;
    }

    public static boolean denies(GameManager manager, ServerPlayer player, Action action) {
        return manager != null && decide(manager, player, action, null) == Decision.DENY;
    }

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
