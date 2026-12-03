package net.methanium.veiled.server.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.item.LanternObservation;
import net.methanium.veiled.network.payload.gameplay.spatial.LanternEmitterPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.LanternEmitterPayload.Anchor;
import net.methanium.veiled.network.payload.gameplay.spatial.LanternEmitterPayload.Emitter;
import net.methanium.veiled.network.payload.gameplay.spatial.LanternEmitterPayload.ObservedItem;
import net.methanium.veiled.network.payload.gameplay.spatial.LanternEmitterPayload.SelfItem;
import net.methanium.veiled.server.item.physical.LanternLightManager.HandExposure;
import net.methanium.veiled.server.item.physical.LanternLightManager.LanternFrame;
import net.methanium.veiled.server.item.physical.LanternLightManager.PhysicalSource;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import org.junit.jupiter.api.Test;

class LanternExposureProjectorTest {
    @Test
    void excludesAProxyOnlyWhenAllPhysicalOwnersHaveGrants() {
        var proxy = new BlockPos(4, 71, 3);
        var heldItem = UUID.randomUUID();
        var droppedItem = UUID.randomUUID();
        var holder = new Anchor(UUID.randomUUID(), 10, InteractionHand.MAIN_HAND);
        var ground = new Anchor(UUID.randomUUID(), 11, null);
        var heldReceipt = new LanternObservation(UUID.randomUUID(), 2);
        var groundReceipt = new LanternObservation(UUID.randomUUID(), 3);
        var physical = Map.of(heldItem, new PhysicalSource(heldItem, 5, heldReceipt, holder.entityUuid(),
            holder.entityNetworkId(), holder.hand(), proxy), droppedItem, new PhysicalSource(droppedItem, 8,
            groundReceipt, ground.entityUuid(), ground.entityNetworkId(), ground.hand(), proxy));
        var frame = new LanternFrame(Map.of(), Map.of(proxy, physical.keySet()), physical);
        var held = new Emitter(heldReceipt.handle(), 2, holder, new SelfItem(heldItem, 5), LanternEmitterPayload.LANTERN);
        var dropped = new Emitter(groundReceipt.handle(), 3, ground, new ObservedItem(groundReceipt), LanternEmitterPayload.LANTERN);

        var partial = LanternExposureProjector.completeGroups(frame, Map.of(heldItem, held));
        assertTrue(partial.emitters().isEmpty());
        assertTrue(partial.groups().isEmpty());

        var complete = LanternExposureProjector.completeGroups(frame, Map.of(heldItem, held, droppedItem, dropped));
        assertEquals(Set.of(held, dropped), Set.copyOf(complete.emitters()));
        assertEquals(proxy, complete.groups().getFirst().proxy());
        assertEquals(Set.of(held.handle(), dropped.handle()), Set.copyOf(complete.groups().getFirst().members()));

        var missingSource = new LanternFrame(Map.of(), Map.of(proxy, physical.keySet()), Map.of(heldItem, physical.get(heldItem)));
        var missing = LanternExposureProjector.completeGroups(missingSource, Map.of(heldItem, held, droppedItem, dropped));
        assertTrue(missing.emitters().isEmpty());
        assertTrue(missing.groups().isEmpty());
    }

    @Test
    void acceptsOnlyTheCurrentCustodyReceiptForTheSameLanternHandle() {
        var item = UUID.randomUUID();
        var handle = UUID.randomUUID();
        var proxy = new BlockPos(4, 71, 3);
        var heldAnchor = new Anchor(UUID.randomUUID(), 10, InteractionHand.MAIN_HAND);
        var dropAnchor = new Anchor(UUID.randomUUID(), 11, null);
        var priorReceipt = new LanternObservation(handle, 2);
        var dropReceipt = new LanternObservation(handle, 3);
        var held = new Emitter(handle, 2, heldAnchor, new SelfItem(item, 5), LanternEmitterPayload.LANTERN);
        var staleDrop = new Emitter(handle, 3, dropAnchor, new ObservedItem(priorReceipt), LanternEmitterPayload.LANTERN);
        var dropped = new Emitter(handle, 3, dropAnchor, new ObservedItem(dropReceipt), LanternEmitterPayload.LANTERN);
        var source = new PhysicalSource(item, 6, dropReceipt, dropAnchor.entityUuid(), dropAnchor.entityNetworkId(), null, proxy);
        var frame = new LanternFrame(Map.of(), Map.of(proxy, Set.of(item)), Map.of(item, source));

        assertTrue(LanternExposureProjector.completeGroups(frame, Map.of(item, held)).emitters().isEmpty());
        assertTrue(LanternExposureProjector.completeGroups(frame, Map.of(item, staleDrop)).emitters().isEmpty());
        var projected = LanternExposureProjector.completeGroups(frame, Map.of(item, dropped));
        assertEquals(List.of(dropped), projected.emitters());
        assertEquals(List.of(handle), projected.groups().getFirst().members());

        var pickupReceipt = new LanternObservation(handle, 4);
        var pickupSource = new PhysicalSource(item, 7, pickupReceipt, heldAnchor.entityUuid(), heldAnchor.entityNetworkId(),
            heldAnchor.hand(), proxy);
        var pickupFrame = new LanternFrame(Map.of(), Map.of(proxy, Set.of(item)), Map.of(item, pickupSource));
        var stalePickup = new Emitter(handle, 4, heldAnchor, new SelfItem(item, 5), LanternEmitterPayload.LANTERN);
        assertTrue(LanternExposureProjector.completeGroups(pickupFrame, Map.of(item, stalePickup)).groups().isEmpty());
    }

    @Test
    void replacementRequiresEveryOwnerToBeVisibleInTheRecipientsHands() {
        var recipient = UUID.randomUUID();
        var main = UUID.randomUUID();
        var off = UUID.randomUUID();
        var hidden = UUID.randomUUID();
        var position = new BlockPos(4, 71, 3);
        var hands = List.of(new HandExposure(main, 2, InteractionHand.MAIN_HAND, position),
            new HandExposure(off, 4, InteractionHand.OFF_HAND, position));

        var shared = new LanternFrame(Map.of(recipient, hands), Map.of(position, Set.of(main, off, hidden)), Map.of());
        var projected = LanternExposureProjector.project(shared, hands);
        assertEquals(List.of(main, off), projected.stream().map(exposure -> exposure.lanternId()).toList());
        assertTrue(projected.stream().noneMatch(exposure -> exposure.completeProxyGroup()));

        var local = new LanternFrame(Map.of(recipient, hands), Map.of(position, Set.of(main, off)), Map.of());
        assertTrue(LanternExposureProjector.project(local, hands).stream().allMatch(exposure -> exposure.completeProxyGroup()));

        var duplicate = List.of(hands.getFirst(), hands.getFirst());
        assertTrue(LanternExposureProjector.project(local, duplicate).stream().noneMatch(exposure -> exposure.completeProxyGroup()));
    }

    @Test
    void capturedProxyOwnersAndHandExposuresRemainFrozenWhenLiveStateChanges() {
        var recipient = UUID.randomUUID();
        var item = UUID.randomUUID();
        var position = new BlockPos(4, 71, 3);
        var hands = new ArrayList<>(List.of(new HandExposure(item, 1, InteractionHand.MAIN_HAND, position)));
        var owners = new HashSet<>(List.of(item));
        var frame = new LanternFrame(Map.of(recipient, hands), Map.of(position, owners), Map.of());

        hands.clear();
        owners.add(UUID.randomUUID());

        var projected = LanternExposureProjector.project(frame, frame.hands().get(recipient));
        assertEquals(1, projected.size());
        assertTrue(projected.getFirst().completeProxyGroup());
    }
}
