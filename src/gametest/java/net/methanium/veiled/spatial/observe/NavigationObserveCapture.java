package net.methanium.veiled.spatial.observe;

import static net.methanium.veiled.spatial.observe.NavigationObserveFixture.ORIGIN;

import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
final class NavigationObserveCapture {
    private static final int FRAME_LIMIT = 900;

    private final ClientGameTestContext test;
    private final NavigationScene scene;
    private final NavigationScenario.Camera view;
    private final Path output;
    private final boolean capture;
    private final boolean inputWalking;
    private final NavigationObservation observation;
    private final Vec3 origin = Vec3.atLowerCornerOf(ORIGIN);
    private ArmorStand camera;
    private Vec3[] overview;
    private boolean hudWasHidden;

    NavigationObserveCapture(ClientGameTestContext test, NavigationScene scene, NavigationScenario.Camera view,
            Path output, boolean capture, boolean inputWalking, NavigationObservation observation) {
        this.test = test;
        this.scene = scene;
        this.view = view;
        this.output = output;
        this.capture = capture;
        this.inputWalking = inputWalking;
        this.observation = observation;
    }

    void startCamera() {
        if (!capture) return;
        // Captures show the world only: no chat, toasts, or crosshair.
        test.runOnClient(client -> {
            hudWasHidden = client.gui.hud.isHidden();
            if (!hudWasHidden) client.gui.hud.toggle();
            client.gui.toastManager().clear();
        });
        if (inputWalking) return;
        var bounds = scene.localBounds();
        double span = Math.max(bounds.getXsize(), bounds.getZsize());
        var look = (view == null ? bounds.getCenter() : view.lookAt()).add(origin);
        var position = (view == null ? new Vec3(bounds.getCenter().x, bounds.maxY + span * .4 + 3, bounds.maxZ + span * .4)
            : view.position()).add(origin);
        overview = new Vec3[] {position, look};
        test.runOnClient(client -> {
            var stand = new ArmorStand(client.level, position.x, position.y, position.z);
            aim(stand, position, look);
            stand.setInvisible(true);
            camera = stand;
            client.setCameraEntity(stand);
        });
        test.waitTicks(20);
    }

    void restoreCamera() {
        if (!capture) return;
        test.runOnClient(client -> {
            if (client.gui.hud.isHidden() != hudWasHidden) client.gui.hud.toggle();
            client.setCameraEntity(client.player);
        });
        camera = null;
    }

    void firstPerson(String name) {
        if (!capture) return;
        var stand = camera;
        test.runOnClient(client -> client.setCameraEntity(client.player));
        test.waitTick();
        screenshot(name);
        if (stand != null) test.runOnClient(client -> client.setCameraEntity(stand));
    }

    private static void aim(ArmorStand stand, Vec3 position, Vec3 look) {
        var delta = look.subtract(position);
        stand.setPos(position);
        stand.setYHeadRot((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)));
        stand.setYRot(stand.getYHeadRot());
        stand.setXRot((float) Math.toDegrees(Math.atan2(-delta.y, delta.horizontalDistance())));
        stand.setOldPosAndRot();
    }

    void screenshot(String name) {
        if (!capture) return;
        var stand = camera;
        if (stand != null) test.runOnClient(client -> aim(stand, overview[0], overview[1]));
        var path = test.takeScreenshot(TestScreenshotOptions.of(name).disableCounterPrefix().withDestinationDir(output));
        observation.screenshots.add(output.relativize(path).toString());
    }

    boolean frame(int tick) {
        if (!capture || observation.frames >= FRAME_LIMIT || tick % 2 != 0) return false;
        var stand = camera;
        // Keep the frame looking north as the player moves through the scene.
        if (stand != null && view == null) test.runOnClient(client -> {
            var feet = client.player.position();
            aim(stand, feet.add(0, 6, 6), feet.add(0, 0, -2));
        });
        int frameTick = test.computeOnClient(client -> client.gui.hud.getGuiTicks());
        test.takeScreenshot(TestScreenshotOptions.of("frame-%05d".formatted(observation.frames)).disableCounterPrefix()
            .withDestinationDir(output.resolve("frames")));
        observation.frames++;
        // Fabric can tick the client while it waits for the screenshot.
        return test.computeOnClient(client -> client.gui.hud.getGuiTicks()) != frameTick;
    }
}
