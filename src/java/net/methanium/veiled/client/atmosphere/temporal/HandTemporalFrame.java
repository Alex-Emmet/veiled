package net.methanium.veiled.client.atmosphere.temporal;

import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import net.methanium.veiled.mixin.client.temporal.HandItemLayers;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

public final class HandTemporalFrame {
    private static final Motion INACTIVE = new Motion(-1, new Matrix4f(), new Matrix4f());
    private static boolean capturing;
    private static boolean multiplePositions;
    private static boolean holdingItem;
    private static int playerId;
    private static Matrix4f projection;
    private static Matrix4f handPose;
    private static HandOwner owner;
    private static Sample previous;
    private static Motion motion = INACTIVE;

    private HandTemporalFrame() {}

    public static void begin(PlayerRenderState player) {
        if (!ClientTemporalFrame.current().active()) return;

        var items = player.firstPersonHandsAndItems;
        boolean mainEmpty = items.mainHandItem.isEmpty();
        boolean offEmpty = items.offHandItem.isEmpty();
        holdingItem = mainEmpty != offEmpty;
        var item = mainEmpty ? items.offHandRenderState : items.mainHandRenderState;
        boolean supportedItem = holdingItem && !item.isAnimated()
            && ((HandItemLayers) item).veiled$activeLayerCount() == 1;
        capturing = player.hasPlayer && player.avatarRenderState != null && (mainEmpty && offEmpty || supportedItem);
        if (capturing) playerId = player.avatarRenderState.id;
        else reset();
    }

    public static void captureProjection(Matrix4fc matrix) {
        if (capturing) projection = new Matrix4f(matrix);
    }

    public static void captureArm(Matrix4fc pose, HumanoidArm arm, PlayerRenderState player) {
        if (!capturing || player.avatarRenderState == null) return;
        if (holdingItem || handPose != null) {
            multiplePositions = true;
            return;
        }

        var avatar = player.avatarRenderState;
        boolean sleeve = arm == HumanoidArm.RIGHT ? avatar.showRightSleeve : avatar.showLeftSleeve;
        owner = new ArmOwner(avatar.id, avatar.skin, arm, sleeve);
        // Vanilla resets the bare arm geometry to its fixed local pose before submission.
        handPose = new Matrix4f(pose);
    }

    public static void captureItem(ItemFeatureRenderer.Submit submit, Matrix4fc pose) {
        if (!capturing || !holdingItem) return;
        var context = submit.displayContext();
        if (handPose != null) {
            multiplePositions = true;
            return;
        }
        if (context != ItemDisplayContext.FIRST_PERSON_LEFT_HAND && context != ItemDisplayContext.FIRST_PERSON_RIGHT_HAND) return;
        var appearance = ActorTemporalFrame.itemAppearance(submit);
        if (appearance == null) return;
        owner = new ItemOwner(playerId, context, appearance);
        handPose = new Matrix4f(pose);
    }

    public static boolean supported() {
        return capturing && !multiplePositions && projection != null && projection.isFinite()
            && handPose != null && handPose.isFinite() && Math.abs(handPose.determinant()) > 1e-8f;
    }

    public static void end(boolean rendered) {
        if (!capturing) return;

        if (rendered && supported()) {
            int frame = SystemTimeUniforms.COUNTER.getAsInt();
            if (previous != null && previous.frame() + 1 == frame && previous.owner().equals(owner)
                    && ClientTemporalFrame.current().consecutive()) {
                Matrix4f currentToPrevious = new Matrix4f(handPose).invert().mulLocal(previous.pose());
                motion = new Motion(frame, currentToPrevious, previous.projection());
            } else {
                motion = INACTIVE;
            }
            previous = new Sample(frame, handPose, projection, owner);
        } else {
            reset();
        }

        capturing = false;
        multiplePositions = false;
        projection = null;
        handPose = null;
        owner = null;
    }

    static void reset() {
        previous = null;
        motion = INACTIVE;
    }

    public static Motion motion() {
        return ClientTemporalFrame.current().active() && motion.frame() == SystemTimeUniforms.COUNTER.getAsInt()
            ? motion : INACTIVE;
    }

    public record Motion(int frame, Matrix4fc currentToPrevious, Matrix4fc previousProjection) {
        public boolean valid() {
            return frame >= 0;
        }
    }

    private record Sample(int frame, Matrix4f pose, Matrix4f projection, HandOwner owner) {}
    private sealed interface HandOwner permits ArmOwner, ItemOwner {}
    private record ItemOwner(int entity, ItemDisplayContext display, ActorTemporalFrame.ItemAppearance appearance) implements HandOwner {}
    private record ArmOwner(int entity, PlayerSkin skin, HumanoidArm arm, boolean sleeve) implements HandOwner {}
}
