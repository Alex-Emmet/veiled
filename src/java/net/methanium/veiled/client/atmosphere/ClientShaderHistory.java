package net.methanium.veiled.client.atmosphere;

import java.lang.ref.WeakReference;
import net.minecraft.client.Minecraft;
import org.joml.Vector2f;

public final class ClientShaderHistory {
    private static int epoch = 1;
    private static int cloudEpoch = 1;
    private static int opticalEpoch = 1;
    private static Vector2f cloudShapeEpoch = new Vector2f(1, 0);
    private static Vector2f value = new Vector2f(1, 0);
    private static WeakReference<Object> observedWorld = new WeakReference<>(null);
    private static WeakReference<Object> observedConnection = new WeakReference<>(null);

    private ClientShaderHistory() {}

    public static Vector2f uniform() {
        var client = Minecraft.getInstance();
        var world = client.level;
        var connection = client.getConnection();

        if (world != observedWorld.get() || connection != observedConnection.get()) {
            observedWorld = new WeakReference<>(world);
            observedConnection = new WeakReference<>(connection);
            invalidateOpticalScene();
        }
        return value;
    }

    public static int opticalEpoch() {
        uniform();
        return opticalEpoch;
    }

    public static Vector2f cloudShapeEpoch() { return cloudShapeEpoch; }

    public static void resourcesReloaded() {
        invalidateOpticalScene();
        if (++cloudEpoch == 0) cloudEpoch = 1;
        cloudShapeEpoch = new Vector2f(cloudEpoch & 0xffff, cloudEpoch >>> 16);
    }

    public static void invalidateOpticalScene() {
        if (++opticalEpoch == 0) opticalEpoch = 1;
        invalidate();
    }

    public static void invalidate() {
        if (++epoch == 0) epoch = 1;
        value = new Vector2f(epoch & 0xffff, epoch >>> 16);
    }
}
