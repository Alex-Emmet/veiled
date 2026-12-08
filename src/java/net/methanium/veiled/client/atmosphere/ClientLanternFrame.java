package net.methanium.veiled.client.atmosphere;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.LongConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.atmosphere.temporal.ClientLightingChanges.ReactiveRegion;
import net.methanium.veiled.item.LanternObservation;
import net.methanium.veiled.item.VeiledItems;
import net.irisshaders.iris.mixin.GameRendererAccessor;
import net.methanium.veiled.network.payload.gameplay.spatial.LanternEmitterPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.LanternEmitterPayload.Emitter;
import net.methanium.veiled.network.payload.gameplay.spatial.LanternEmitterPayload.ObservedItem;
import net.methanium.veiled.network.payload.gameplay.spatial.LanternEmitterPayload.SelfItem;
import net.methanium.veiled.network.payload.gameplay.spatial.LocalLanternProxyPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

public final class ClientLanternFrame {
    private static final RenderStateDataKey<WorldAnchor> ANCHOR = RenderStateDataKey.create(() -> "Veiled lantern anchor");
    private static final SubmitNodeStorage SUBMISSIONS = new SubmitNodeStorage();
    private static final ArrayDeque<WorldCapture> VIEWS = new ArrayDeque<>();
    private static List<Source> current = List.of();
    private static Replay replay;

    private ClientLanternFrame() {}

    public static boolean clear() {
        var view = VIEWS.peek();
        if (view != null) view.sourceHistoryComplete = false;
        boolean changed = !current.isEmpty();
        current = List.of();
        return changed;
    }

    public static void enterView(CameraRenderState camera, boolean includesLanterns, boolean alternate) {
        var client = Minecraft.getInstance();
        var view = new WorldCapture(camera, includesLanterns ? ClientLanternEmitters.current(client) : null);
        VIEWS.push(view);
        if (alternate) view.previousSources = current;
        if (alternate) current = List.of();
    }

    public static void leaveView() {
        var previous = VIEWS.pop().previousSources;
        if (previous != null) current = previous;
    }

    public static void extractAnchor(Entity entity, EntityRenderState state) {
        var groundReceipt = entity instanceof ItemEntity item ? item.getItem().get(VeiledItems.LANTERN_OBSERVATION) : null;
        if (entity instanceof net.minecraft.world.entity.player.Player || groundReceipt != null) {
            state.setData(ANCHOR, new WorldAnchor(entity.getUUID(), entity.getId(), groundReceipt));
        }
    }

    private static void bindEntity(Minecraft client, WorldCapture capture, WorldAnchor anchor) {
        var entity = liveEntity(client, anchor.entityUuid(), anchor.networkId());
        if (entity == null || entity.isInvisibleTo(client.player)) return;

        capture.entity = entity;
        if (entity instanceof ItemEntity item && anchor.groundReceipt() != null) {
            var grant = capture.grant(null);
            if (grant != null && grant.receipt() instanceof ObservedItem receipt
                    && receipt.stamp().equals(anchor.groundReceipt())
                    && represents(item.getItem(), grant)) capture.emitter = grant;
        }
    }

    private static Entity liveEntity(Minecraft client, UUID entityUuid, int networkId) {
        var entity = client.level.getEntity(networkId);
        return entity != null && !entity.isRemoved() && !entity.isSpectator()
            && entityUuid.equals(entity.getUUID()) ? entity : null;
    }

    public static void beginHand(InteractionHand hand, ItemStack stack) {
        var capture = VIEWS.peek();
        if (capture == null || !(capture.entity instanceof LivingEntity entity)) return;
        var client = Minecraft.getInstance();
        if (capture.camera.isFirstPerson && capture.entity == client.getCameraEntity()) return;

        var grant = capture.grant(hand);
        if (grant != null && represents(stack, grant) && represents(entity.getItemInHand(hand), grant)) {
            capture.emitter = grant;
        }
    }

    public static void endHand() {
        var capture = VIEWS.peek();
        if (capture != null && capture.entity instanceof LivingEntity) capture.emitter = null;
    }

    public static void captureWorldItem(ItemFeatureRenderer.Submit item) {
        var capture = VIEWS.peek();
        if (capture == null || capture.emitter == null) return;

        var position = anchor(item);
        if (position == null || !position.isFinite()) return;
        UUID handle = capture.emitter.handle();
        if (capture.positions.putIfAbsent(handle, position) != null) capture.ambiguous.add(handle);
    }

    public static boolean prepare(Minecraft client, CameraRenderState camera, LanternSourceTexture texture,
            LongConsumer submitted) {
        var previous = current;
        clear();
        var capture = VIEWS.peek();
        if (capture == null || capture.camera != camera || capture.snapshot != ClientLanternEmitters.current(client)
                || texture == null) return !previous.isEmpty();
        if (capture.snapshot == null) {
            capture.sourceHistoryComplete = true;
            return !previous.isEmpty();
        }

        capture.positions.clear();
        capture.ambiguous.clear();
        captureWorld(client, camera, capture);
        captureFirstPerson(client, camera, capture);
        var next = new ArrayList<Source>();
        var grouped = new HashSet<UUID>();
        for (var group : capture.snapshot.groups()) {
            grouped.addAll(group.members());
            if (!ClientLanternProxy.installed(client.level, group.proxy())
                    || next.size() + group.members().size() > RendererContract.LANTERN_SOURCE_CAPACITY) continue;

            var members = new ArrayList<Source>();
            int first = next.size();
            int count = group.members().size();
            for (var handle : group.members()) {
                var grant = capture.snapshot.emitters().stream()
                    .filter(emitter -> emitter.handle().equals(handle)).findFirst().orElseThrow();
                var source = capture.source(client, grant, group.proxy(), first, count);
                if (source != null) members.add(source);
            }
            if (members.size() == count) next.addAll(members);
        }

        for (var grant : capture.snapshot.emitters()) {
            if (grouped.contains(grant.handle()) || next.size() == RendererContract.LANTERN_SOURCE_CAPACITY) continue;
            var source = capture.source(client, grant, null, next.size(), 1);
            if (source != null) next.add(source);
        }

        var prepared = List.copyOf(next);
        boolean changed = !previous.equals(prepared);
        if (!prepared.isEmpty() && texture.upload(prepared, camera.pos, changed, submitted)) current = prepared;
        capture.sourceHistoryComplete = current.size() == capture.snapshot.emitters().size();
        return !previous.equals(current);
    }

    private static void captureWorld(Minecraft client, CameraRenderState camera, WorldCapture world) {
        if (world.snapshot.emitters().isEmpty()) return;

        var dispatcher = client.getEntityRenderDispatcher();
        var states = client.gameRenderer.gameRenderState().levelRenderState.entityRenderStates;
        // Iris computes light before LevelRenderer submits and clears these current-view render states.
        for (var state : states) {
            var anchor = state.getData(ANCHOR);
            if (anchor == null || state.isInvisible) continue;

            var grants = world.snapshot.emitters().stream().filter(grant ->
                grant.anchor().entityNetworkId() == anchor.networkId()
                    && grant.anchor().entityUuid().equals(anchor.entityUuid())).toList();
            if (grants.isEmpty()) continue;

            bindEntity(client, world, anchor);
            try {
                if (world.entity != null) {
                    dispatcher.submit(state, camera, state.x - camera.pos.x, state.y - camera.pos.y,
                        state.z - camera.pos.z, new PoseStack(), SUBMISSIONS);
                }
            } catch (RuntimeException failure) {
                for (var grant : grants) world.ambiguous.add(grant.handle());
                Veiled.LOGGER.debug("Unable to capture world lantern position", failure);
            } finally {
                world.entity = null;
                world.emitter = null;
                SUBMISSIONS.getSubmitsPerOrder().clear();
            }
        }
    }

    private static void captureFirstPerson(Minecraft client, CameraRenderState camera, WorldCapture world) {
        var payload = ClientLanternProxy.exposureForCurrentPlayer(client);
        if (payload == null || payload.exposures().isEmpty() || !camera.isFirstPerson || camera.isPanoramicMode
                || client.player.isSleeping() || client.gui.hud.isHidden()) return;

        var renderer = client.gameRenderer;
        var player = renderer.gameRenderState().levelRenderState.playerRenderState;
        if (!player.hasPlayer || player.avatarRenderState == null
                || player.avatarRenderState.id != payload.entityNetworkId()) return;

        var bob = new PoseStack();
        var rendererAccess = (GameRendererAccessor) renderer;
        rendererAccess.invokeBobHurt(camera, bob);
        if (client.options.bobView().get()) rendererAccess.invokeBobView(camera, bob);
        var transform = new Matrix4f(camera.viewRotationMatrix).invert().mul(bob.last().pose());
        var capture = new Replay(payload, transform, new Vector3f[2]);
        replay = capture;
        try {
            renderer.firstPersonHandsAndItemsRenderer.submitHandsWithItems(
                client.getDeltaTracker().getGameTimeDeltaPartialTick(true), new PoseStack(), SUBMISSIONS,
                player, player.firstPersonHandsAndItems);
            for (var grant : world.snapshot.emitters()) {
                var anchor = grant.anchor();
                if (!(grant.receipt() instanceof SelfItem receipt) || !anchor.entityUuid().equals(client.player.getUUID())
                        || anchor.entityNetworkId() != client.player.getId()
                        || payload.exposures().stream().noneMatch(exposure -> matches(exposure, receipt, anchor.hand()))) continue;
                var position = capture.positions()[anchor.hand().ordinal()];
                if (position != null) world.positions.put(grant.handle(), position);
            }
        } catch (RuntimeException failure) {
            Veiled.LOGGER.debug("Unable to capture first-person lantern positions", failure);
        } finally {
            replay = null;
            SUBMISSIONS.getSubmitsPerOrder().clear();
        }
    }

    public static boolean isReplay(SubmitNodeCollector collector) {
        return replay != null && collector == SUBMISSIONS;
    }

    public static boolean authorizedHand(InteractionHand hand, ItemStack stack) {
        return replay.payload().exposures().stream().anyMatch(exposure ->
            exposure.hand() == hand && ClientLanternProxy.represents(stack, exposure));
    }

    public static void captureHand(InteractionHand hand) {
        var matches = new ArrayList<Vector3f>(1);
        SUBMISSIONS.drainPhases(phase -> phase.sortInto((node, ordered) -> {
            if (node instanceof ItemFeatureRenderer.Submit item) {
                var pose = anchor(item);
                if (pose != null) matches.add(pose);
            }
        }));
        if (matches.size() != 1) return;

        var pose = replay.worldFromHand().transformPosition(matches.getFirst());
        if (pose.isFinite() && pose.lengthSquared() < 4.0f) replay.positions()[hand.ordinal()] = pose;
    }

    private static Vector3f anchor(ItemFeatureRenderer.Submit item) {
        if (item.quads().stream().noneMatch(quad ->
                quad.materialInfo().sprite().contents().name().equals(Veiled.id("item/lantern")))) return null;

        // The luminous region's center in the authored item sprite.
        return item.pose().pose().transformPosition(new Vector3f(0.5f, 0.43f, 0.5f));
    }

    private static boolean represents(ItemStack stack, Emitter grant) {
        return switch (grant.receipt()) {
            case SelfItem receipt -> ClientLanternProxy.represents(stack, receipt.itemId(), receipt.itemRevision());
            case ObservedItem receipt -> stack.getItem() == VeiledItems.LANTERN
                && receipt.stamp().equals(stack.get(VeiledItems.LANTERN_OBSERVATION));
        };
    }

    private static boolean matches(LocalLanternProxyPayload.Exposure exposure, SelfItem receipt, InteractionHand hand) {
        return exposure.hand() == hand && exposure.lanternId().equals(receipt.itemId())
            && exposure.itemRevision() == receipt.itemRevision();
    }

    public static boolean active() { return !current.isEmpty(); }

    public static ReactiveRegion influence() {
        ReactiveRegion bounds = null;
        int reach = RendererContract.LPV_DIRECT_SUPPORT_HALO;
        for (var source : current) {
            var point = source.point();
            var proxy = source.proxy();
            var support = new ReactiveRegion(point.x - reach, point.y - reach, point.z - reach,
                point.x + reach, point.y + reach, point.z + reach);
            if (proxy != null) {
                support = support.union(new ReactiveRegion(proxy.getX() - reach, proxy.getY() - reach, proxy.getZ() - reach,
                    proxy.getX() + 1 + reach, proxy.getY() + 1 + reach, proxy.getZ() + 1 + reach));
            }
            bounds = support.union(bounds);
        }
        return bounds;
    }

    public static boolean sourceHistoryComplete() {
        var view = VIEWS.peek();
        return view != null && view.sourceHistoryComplete;
    }

    record Source(Emitter grant, BlockPos proxy, int first, int count, int selfHand, Vec3 point) {}
    private record Replay(LocalLanternProxyPayload payload, Matrix4f worldFromHand, Vector3f[] positions) {}
    private record WorldAnchor(UUID entityUuid, int networkId, LanternObservation groundReceipt) {}

    private static final class WorldCapture {
        List<Source> previousSources;
        boolean sourceHistoryComplete;
        final CameraRenderState camera;
        final LanternEmitterPayload snapshot;
        final HashMap<UUID, Vector3f> positions = new HashMap<>();
        final HashSet<UUID> ambiguous = new HashSet<>();
        Entity entity;
        Emitter emitter;

        WorldCapture(CameraRenderState camera, LanternEmitterPayload snapshot) {
            this.camera = camera;
            this.snapshot = snapshot;
        }

        Emitter grant(InteractionHand hand) {
            return snapshot.emitters().stream().filter(candidate -> candidate.anchor().entityNetworkId() == entity.getId()
                && candidate.anchor().entityUuid().equals(entity.getUUID()) && candidate.anchor().hand() == hand)
                .findFirst().orElse(null);
        }

        Source source(Minecraft client, Emitter grant, BlockPos proxy, int first, int count) {
            var position = positions.get(grant.handle());
            if (position == null || ambiguous.contains(grant.handle())) return null;

            var anchor = grant.anchor();
            var entity = liveEntity(client, anchor.entityUuid(), anchor.entityNetworkId());
            if (entity == null || (!(camera.isFirstPerson && entity == client.player) && entity.isInvisibleTo(client.player)))
                return null;

            var stack = switch (entity) {
                case ItemEntity item when anchor.hand() == null -> item.getItem();
                case LivingEntity living when anchor.hand() != null -> living.getItemInHand(anchor.hand());
                default -> ItemStack.EMPTY;
            };
            if (!represents(stack, grant)) return null;

            int self = 0;
            if (grant.receipt() instanceof SelfItem receipt) {
                if (entity != client.player) return null;
                var selfExposure = ClientLanternProxy.exposureForCurrentPlayer(client);
                if (selfExposure == null || selfExposure.exposures().stream().noneMatch(exposure ->
                        matches(exposure, receipt, anchor.hand()) && Objects.equals(proxy, exposure.proxyPosition()))) return null;
                self = anchor.hand() == InteractionHand.MAIN_HAND ? 1 : 2;
            }
            return new Source(grant, proxy, first, count, self, camera.pos.add(position.x, position.y, position.z));
        }
    }
}
