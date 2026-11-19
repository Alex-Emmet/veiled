package net.methanium.veiled.server.item.physical;

import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.server.item.*;

import net.methanium.veiled.game.session.state.*;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Owns temporary light blocks in the active disposable match world. */
public final class LanternLightManager {
    public record ActiveLanternLight(UUID playerId, UUID lanternItemId, BlockPos lightPosition) {}
    public record ManagedLight(BlockPos position, BlockState originalState, BlockState installedState,
            Set<UUID> owners) {
        public ManagedLight { owners = Set.copyOf(owners); }
    }

    private final Map<UUID, ActiveLanternLight> byPlayer = new HashMap<>();
    private final Map<BlockPos, ManagedLight> byPosition = new HashMap<>();

    public void tick(GameSession session, ServerLevel level, Function<UUID, ServerPlayer> players) {
        java.util.Set<UUID> seen = new java.util.HashSet<>();
        for (var participant : session.players()) {
            UUID playerId = participant.id();
            ServerPlayer player = players.apply(playerId);
            UUID lanternId = player == null || player.level() != level || player.isSpectator()
                ? null : heldLantern(session, playerId);
            if (lanternId == null) {
                remove(playerId, level);
                continue;
            }
            seen.add(playerId);
            ActiveLanternLight previous = byPlayer.get(playerId);
            if (previous != null && previous.lanternItemId().equals(lanternId)
                    && previous.lightPosition().distManhattan(player.blockPosition()) <= 3
                    && byPosition.containsKey(previous.lightPosition())) continue;
            BlockPos desired = findAir(level, player.blockPosition());
            if (desired == null) {
                remove(playerId, level);
                continue;
            }
            if (previous != null && previous.lanternItemId().equals(lanternId)
                    && previous.lightPosition().equals(desired)) continue;
            if (!acquire(playerId, desired, level)) continue;
            byPlayer.put(playerId, new ActiveLanternLight(playerId, lanternId, desired.immutable()));
            if (previous != null && previous.lightPosition().equals(desired)) {
                byPlayer.put(playerId, new ActiveLanternLight(playerId, lanternId, desired.immutable()));
            } else if (previous != null) {
                release(playerId, previous.lightPosition(), level);
            }
        }
        for (UUID playerId : java.util.List.copyOf(byPlayer.keySet())) {
            if (!seen.contains(playerId)) remove(playerId, level);
        }
    }

    public void clear(ServerLevel level) {
        for (UUID playerId : java.util.List.copyOf(byPlayer.keySet())) remove(playerId, level);
    }

    public void removePlayer(UUID playerId, ServerLevel level) { remove(playerId, level); }

    public Map<UUID, ActiveLanternLight> snapshot() { return Map.copyOf(byPlayer); }

    private boolean acquire(UUID playerId, BlockPos position, ServerLevel level) {
        ManagedLight current = byPosition.get(position);
        if (current != null) {
            if (!level.getBlockState(position).equals(current.installedState())) {
                byPosition.remove(position);
                return false;
            }
            var owners = new java.util.HashSet<>(current.owners());
            owners.add(playerId);
            byPosition.put(position, new ManagedLight(position, current.originalState(), current.installedState(), owners));
            return true;
        }
        BlockState original = level.getBlockState(position);
        if (!original.isAir()) return false;
        BlockState installed = Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 15);
        if (!level.setBlock(position, installed, net.minecraft.world.level.block.Block.UPDATE_ALL)) return false;
        byPosition.put(position, new ManagedLight(position.immutable(), original, installed, Set.of(playerId)));
        return true;
    }

    private UUID heldLantern(GameSession session, UUID playerId) {
        return session.items().itemsHeldBy(playerId).stream().map(session.items()::require)
            .filter(item -> item.kind() == ItemKind.LANTERN)
            .filter(item -> item.location() instanceof ItemLocation.Held held && held.playerId().equals(playerId))
            .map(item -> item.id()).findFirst().orElse(null);
    }

    private BlockPos findAir(ServerLevel level, BlockPos origin) {
        for (int radius = 0; radius <= 2; radius++) {
            for (int y = 0; y <= 1; y++) {
                for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    BlockPos candidate = origin.offset(dx, y, dz);
                    if (level.getBlockState(candidate).isAir()) return candidate;
                }
            }
        }
        return null;
    }

    private void remove(UUID playerId, ServerLevel level) {
        ActiveLanternLight light = byPlayer.remove(playerId);
        if (light == null) return;
        release(playerId, light.lightPosition(), level);
    }

    private void release(UUID playerId, BlockPos position, ServerLevel level) {
        ManagedLight current = byPosition.get(position);
        if (current == null) return;
        var owners = new java.util.HashSet<>(current.owners());
        owners.remove(playerId);
        if (!owners.isEmpty()) {
            byPosition.put(position, new ManagedLight(position, current.originalState(), current.installedState(), owners));
            return;
        }
        byPosition.remove(position);
        if (level.getBlockState(position).equals(current.installedState())) {
            level.setBlock(position, current.originalState(), net.minecraft.world.level.block.Block.UPDATE_ALL);
        }
    }
}
