package net.methanium.veiled.client.atmosphere.temporal;

import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerSkin;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

public final class HandTemporalFrame {
    private static final Motion INACTIVE = new Motion(-1, new Matrix4f(), new Matrix4f());
    private static boolean capturing;
    private static boolean multipleArms;
    private static Matrix4f projection;
    private static Matrix4f armPose;
    private static Owner owner;
    private static Sample previous;
    private static Motion motion = INACTIVE;

    private HandTemporalFrame() {}

    public static void begin(PlayerRenderState player) {
        if (!ClientTemporalFrame.current().active()) return;

        var items = player.firstPersonHandsAndItems;
        capturing = player.hasPlayer && items.mainHandItem.isEmpty() && items.offHandItem.isEmpty();
        if (!capturing) reset();
    }

    public static void captureProjection(Matrix4fc matrix) {
        if (capturing) projection = new Matrix4f(matrix);
    }

    public static void captureArm(Matrix4fc pose, HumanoidArm arm, PlayerRenderState player) {
        if (!capturing || player.avatarRenderState == null) return;
        if (armPose != null) {
            multipleArms = true;
            return;
        }

        var avatar = player.avatarRenderState;
        boolean sleeve = arm == HumanoidArm.RIGHT ? avatar.showRightSleeve : avatar.showLeftSleeve;
        owner = new Owner(avatar.id, avatar.skin, arm, sleeve);
        // Vanilla resets the bare arm geometry to its fixed local pose before submission.
        armPose = new Matrix4f(pose);
    }

    public static boolean supported() {
        return capturing && !multipleArms && projection != null && projection.isFinite()
            && armPose != null && armPose.isFinite() && Math.abs(armPose.determinant()) > 1e-8f;
    }

    public static void end(boolean rendered) {
        if (!capturing) return;

        if (rendered && supported()) {
            int frame = SystemTimeUniforms.COUNTER.getAsInt();
            if (previous != null && previous.frame() + 1 == frame && previous.owner().equals(owner)
                    && ClientTemporalFrame.current().consecutive()) {
                Matrix4f currentToPrevious = new Matrix4f(armPose).invert().mulLocal(previous.pose());
                motion = new Motion(frame, currentToPrevious, previous.projection());
            } else {
                motion = INACTIVE;
            }
            previous = new Sample(frame, armPose, projection, owner);
        } else {
            reset();
        }

        capturing = false;
        multipleArms = false;
        projection = null;
        armPose = null;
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

    private record Sample(int frame, Matrix4f pose, Matrix4f projection, Owner owner) {}
    private record Owner(int entity, PlayerSkin skin, HumanoidArm arm, boolean sleeve) {}
}
