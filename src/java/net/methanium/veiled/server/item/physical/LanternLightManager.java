package net.methanium.veiled.server.item.physical;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.server.item.ItemStackAdapter;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Owns temporary light blocks in the disposable match world. */
public final class LanternLightManager {
    public record HandExposure(UUID itemId, long itemRevision, InteractionHand hand, BlockPos proxyPosition) {}

    private record ActiveLight(BlockPos position, UUID holder) {}
    private record ManagedLight(BlockState original, Set<UUID> owners) {}

    private static final BlockState PROXY = Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 15);

    private final ItemStackAdapter stacks = new ItemStackAdapter();
    private final Map<UUID, ActiveLight> byItem = new HashMap<>();
    private final Map<BlockPos, ManagedLight> byPosition = new HashMap<>();
    private final Set<BlockPos> pendingRestoration = new HashSet<>();
    private boolean closed;

    public Map<UUID, List<HandExposure>> tick(GameSession session, ServerLevel level, Function<UUID, ServerPlayer> players) {
        if (closed) return Map.of();

        var hands = new HashMap<UUID, List<HandExposure>>();
        var seen = new HashSet<UUID>();
        UUID matchId = session.matchId().value();
        for (var participant : session.players()) {
            var player = players.apply(participant.id());
            if (player == null || player.level() != level || player.isSpectator()) continue;

            for (var hand : InteractionHand.values()) {
                var item = stacks.held(player, hand, ItemKind.LANTERN, matchId, session.items());
                if (item == null) continue;

                seen.add(item.id());
                var proxyPosition = update(item.id(), player.blockPosition(), player.getUUID(), level);
                hands.computeIfAbsent(player.getUUID(), ignored -> new ArrayList<>(2))
                    .add(new HandExposure(item.id(), item.revision(), hand, proxyPosition));
            }
        }

        for (UUID itemId : session.items().groundedLanterns()) {
            var item = session.items().require(itemId);
            var ground = (ItemLocation.Ground) item.location();
            if (!(level.getEntity(ground.entityId()) instanceof ItemEntity entity) || entity.isRemoved()) continue;

            var represented = stacks.validate(entity.getItem(), matchId, session.items());
            if (!item.equals(represented)) continue;

            seen.add(itemId);
            update(itemId, entity.blockPosition(), null, level);
        }

        for (UUID itemId : List.copyOf(byItem.keySet())) {
            if (!seen.contains(itemId)) remove(itemId);
        }
        restoreReleased(level);
        return hands;
    }

    private BlockPos update(UUID itemId, BlockPos origin, UUID holder, ServerLevel level) {
        var previous = byItem.get(itemId);
        var previousPosition = previous == null ? null : previous.position();
        int drift = holder == null ? 1 : 3;
        if (previousPosition != null && previousPosition.distManhattan(origin) <= drift
                && installedAt(itemId, level, previousPosition)) {
            if (!java.util.Objects.equals(previous.holder(), holder)) {
                byItem.put(itemId, new ActiveLight(previousPosition, holder));
            }
            return previousPosition;
        }

        var desired = findAir(level, origin);
        if (desired == null || !acquire(itemId, desired, level)) {
            remove(itemId);
            return null;
        }

        byItem.put(itemId, new ActiveLight(desired, holder));
        if (previousPosition != null && !previousPosition.equals(desired)) release(itemId, previousPosition);
        return desired;
    }

    public void clear(ServerLevel level) {
        closed = true;
        for (UUID itemId : List.copyOf(byItem.keySet())) remove(itemId);
        restoreReleased(level);
        if (!pendingRestoration.isEmpty()) throw new IllegalStateException("Lantern light restoration is pending");
    }

    public void removePlayer(UUID playerId, ServerLevel level) {
        for (UUID itemId : List.copyOf(byItem.keySet())) {
            if (playerId.equals(byItem.get(itemId).holder())) remove(itemId);
        }
        restoreReleased(level);
    }

    private boolean acquire(UUID itemId, BlockPos position, ServerLevel level) {
        var current = byPosition.get(position);
        if (current != null && level.getBlockState(position).equals(PROXY)) {
            current.owners().add(itemId);
            pendingRestoration.remove(position);
            return true;
        }

        if (current != null) {
            byPosition.remove(position);
            pendingRestoration.remove(position);
        }

        BlockState original = level.getBlockState(position);
        if (!original.isAir() || !level.setBlock(position, PROXY, Block.UPDATE_ALL)) return false;

        byPosition.put(position, new ManagedLight(original, new HashSet<>(Set.of(itemId))));
        return true;
    }

    private boolean stillInstalled(ServerLevel level, BlockPos position) {
        return byPosition.containsKey(position) && level.hasChunkAt(position) && level.getBlockState(position).equals(PROXY);
    }

    private boolean installedAt(UUID itemId, ServerLevel level, BlockPos position) {
        return stillInstalled(level, position) && byPosition.get(position).owners().contains(itemId);
    }

    private BlockPos findAir(ServerLevel level, BlockPos origin) {
        for (int radius = 0; radius <= 2; radius++) {
            for (int y = 0; y <= 1; y++) {
                for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;

                    BlockPos candidate = origin.offset(dx, y, dz);
                    if (level.isInWorldBounds(candidate) && level.hasChunkAt(candidate)
                            && (level.getBlockState(candidate).isAir() || stillInstalled(level, candidate))) return candidate;
                }
            }
        }
        return null;
    }

    private void remove(UUID itemId) {
        var light = byItem.remove(itemId);
        if (light != null) release(itemId, light.position());
    }

    private void release(UUID itemId, BlockPos position) {
        var current = byPosition.get(position);
        if (current != null && current.owners().remove(itemId) && current.owners().isEmpty()) {
            pendingRestoration.add(position);
        }
    }

    private void restoreReleased(ServerLevel level) {
        var positions = pendingRestoration.iterator();
        while (positions.hasNext()) {
            var position = positions.next();
            if (!closed && !level.hasChunkAt(position)) continue;

            var current = byPosition.get(position);
            if (!level.getBlockState(position).equals(PROXY)
                    || level.setBlock(position, current.original(), Block.UPDATE_ALL)) {
                byPosition.remove(position);
                positions.remove();
            }
        }
    }
}
