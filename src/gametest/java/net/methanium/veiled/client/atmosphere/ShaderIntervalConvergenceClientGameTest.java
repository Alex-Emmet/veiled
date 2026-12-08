package net.methanium.veiled.client.atmosphere;

import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.captureWithDiagnostics;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.configureShader;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.inShaderWorld;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.requireOptions;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.CameraType;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;

@SuppressWarnings("UnstableApiUsage")
public final class ShaderIntervalConvergenceClientGameTest implements FabricClientGameTest {
    private static final int WIDTH = 854;
    private static final int HEIGHT = 480;
    private static final int NOON = 6000;
    private static final int CAPTURE_TIMEOUT_TICKS = 1200;
    private static final int CAPTURE_POLL_TICKS = 10;
    private static final BlockPos RECEIVER = new BlockPos(8, 102, 4);
    private static final BlockPos UNSUPPORTED = new BlockPos(2, 102, 8);
    private static final BlockPos CUTOUT = new BlockPos(4, 102, 8);
    private static final BlockPos ANIMATION = new BlockPos(6, 101, 8);

    // View 29 encodes age in blue bits 0–2 and current solve dependencies in bits 3–7.
    private static final int MATURE = 7;
    private static final int CELESTIAL_INTERVAL_WITH_UNSUPPORTED_TOPOLOGY = 8 | 16 | 32;
    private static final int CUTOUT_DEPENDENCY = 64;
    private static final int ANIMATED_ATLAS = 128;
    private static final int BOUND_AT_BUDGET = 8;

    @Override public void runTest(ClientGameTestContext test) {
        var viewport = test.computeOnClient(client -> {
            var window = client.getWindow();
            var previous = new Viewport(window.getScreenWidth(), window.getScreenHeight(),
                client.options.fov().get(), client.options.getCameraType(), client.gui.hud.isHidden());
            window.setWindowed(WIDTH, HEIGHT);
            client.options.fov().set(70);
            client.options.setCameraType(CameraType.FIRST_PERSON);
            if (!previous.hudHidden()) client.gui.hud.toggle();
            return previous;
        });
        try {
            var options = new Properties();
            for (String option : Set.of("VEILED_LPV", "VEILED_DIRECT_BLOCK_LIGHTS", "DIRECTIONAL_LIGHTING",
                    "VEILED_CELESTIAL_SHADOWS")) options.setProperty(option, "true");
            options.setProperty("VEILED_CLOUD_SHADOWS", "false");
            options.setProperty("VEILED_TAA", "false");
            options.setProperty("LPV_SIZE", "32");
            options.setProperty("VEILED_RENDER_DEBUG", "29");
            configureShader(test, options);
            inShaderWorld(test, ShaderIntervalConvergenceClientGameTest::buildCorridor, world -> {
                test.waitFor(client -> client.player.getX() == 4.5 && client.player.getY() == 101
                    && client.player.getZ() == 4.5 && client.player.getYRot() == -90 && client.player.getXRot() == 0
                    && client.level.getOverworldClockTime() == NOON && client.level.getRainLevel(1.0f) == 0.0f
                    && client.level.getBlockState(RECEIVER).is(Blocks.STONE)
                    && client.level.getBrightness(LightLayer.SKY, RECEIVER.west()) == 15
                    && client.level.getBlockState(UNSUPPORTED).is(Blocks.OAK_FENCE)
                    && client.levelRenderer.hasRenderedAllSections(), 600);
                requireOptions(test, options);
                awaitCertificate(test, "celestial", options, 0);

                world.runOnServer(server -> server.overworld().setBlockAndUpdate(CUTOUT, Blocks.DANDELION.defaultBlockState()));
                test.waitFor(client -> client.level.getBlockState(CUTOUT).is(Blocks.DANDELION)
                    && client.levelRenderer.hasRenderedAllSections(), 600);
                awaitCertificate(test, "cutout", options, CUTOUT_DEPENDENCY);

                world.runOnServer(server -> {
                    server.overworld().setBlockAndUpdate(CUTOUT, Blocks.AIR.defaultBlockState());
                    server.overworld().setBlockAndUpdate(ANIMATION, Blocks.PRISMARINE.defaultBlockState());
                });
                test.waitFor(client -> client.level.getBlockState(CUTOUT).isAir()
                    && client.level.getBlockState(ANIMATION).is(Blocks.PRISMARINE)
                    && client.levelRenderer.hasRenderedAllSections(), 600);
                awaitCertificate(test, "animated", options, ANIMATED_ATLAS);
            });
        } finally {
            test.runOnClient(client -> {
                client.getWindow().setWindowed(viewport.width(), viewport.height());
                client.options.fov().set(viewport.fov());
                client.options.setCameraType(viewport.cameraType());
                if (!viewport.hudHidden()) client.gui.hud.toggle();
            });
        }
    }

    private static void buildCorridor(ServerPlayer player) {
        var level = player.level();
        var server = level.getServer();
        level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
        server.setWeatherParameters(0, 0, false, false);
        var clock = level.dimensionType().defaultClock().orElseThrow();
        level.clockManager().setTotalTicks(clock, NOON);
        level.clockManager().setPaused(clock, true);

        // The open shaft admits sky light. Its exact walls extend beyond the 32-cell solve domain's guarded top.
        for (BlockPos pos : BlockPos.betweenClosed(0, 100, 2, 8, 114, 6)) {
            int x = pos.getX(), y = pos.getY(), z = pos.getZ();
            boolean wall = x == 0 || x == 8 || z == 2 || z == 6;
            level.setBlockAndUpdate(pos, (wall || y == 100 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        }
        level.setBlockAndUpdate(UNSUPPORTED.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(UNSUPPORTED, Blocks.OAK_FENCE.defaultBlockState());
        level.setBlockAndUpdate(CUTOUT.below(), Blocks.DIRT.defaultBlockState());
        level.setBlockAndUpdate(ANIMATION, Blocks.STONE.defaultBlockState());
        player.setGameMode(GameType.ADVENTURE);
        player.teleportTo(level, 4.5, 101, 4.5, Set.of(), -90, 0, false);
    }

    private static void awaitCertificate(ClientGameTestContext test, String phase, Properties options, int additionalDependencies) {
        int dependencies = CELESTIAL_INTERVAL_WITH_UNSUPPORTED_TOPOLOGY | additionalDependencies;
        long start = test.computeOnClient(client -> client.level.getGameTime());
        String name = "shader-interval-" + phase;
        Path screenshot = captureWithDiagnostics(test, name + "-first", options);
        var capture = countReceivers(screenshot, dependencies);
        for (int waited = 0; capture.mature() != capture.samples() && waited < CAPTURE_TIMEOUT_TICKS
                && test.computeOnClient(client -> client.level.getGameTime()) - start < CAPTURE_TIMEOUT_TICKS;
                waited += CAPTURE_POLL_TICKS) {
            test.waitTicks(CAPTURE_POLL_TICKS);
            screenshot = captureWithDiagnostics(test, name + "-current", options);
            capture = countReceivers(screenshot, dependencies);
        }
        if (capture.mature() != capture.samples()) {
            throw new AssertionError("Current secondary certificates did not mature for " + phase + " in "
                + CAPTURE_TIMEOUT_TICKS + " ticks. Last capture " + screenshot + " " + new TreeMap<>(capture.evidence()));
        }
    }

    private static ReceiverCapture countReceivers(Path screenshot, int dependencies) {
        try {
            var image = ImageIO.read(screenshot.toFile());
            if (image.getWidth() != WIDTH || image.getHeight() != HEIGHT) {
                throw new AssertionError("Unexpected view 29 capture size " + image.getWidth() + "x" + image.getHeight());
            }
            // These central rays hit the interior of RECEIVER's west face, clear of the block edges.
            int half = HEIGHT / 32;
            int samples = 4 * half * half;
            int mature = 0, current = 0, overBudget = 0, uncertifiedWithinBudget = 0;
            int minAge = MATURE + 1, maxAge = 0, maxBound = 0, maxRepair = 0;
            var dependencyCounts = new TreeMap<Integer, Integer>();
            int[] rejection = new int[6];
            for (int y = HEIGHT / 2 - half; y < HEIGHT / 2 + half; y++) {
                for (int x = WIDTH / 2 - half; x < WIDTH / 2 + half; x++) {
                    int rgb = image.getRGB(x, y);
                    int bound = (rgb >>> 16) & 255;
                    int repair = (rgb >>> 8) & 255;
                    int age = rgb & MATURE;
                    int observedDependencies = rgb & 248;
                    dependencyCounts.merge(observedDependencies, 1, Integer::sum);
                    maxRepair = Math.max(maxRepair, repair);
                    if (bound >= 250) {
                        rejection[bound - 250]++;
                        continue;
                    }
                    minAge = Math.min(minAge, age);
                    maxAge = Math.max(maxAge, age);
                    maxBound = Math.max(maxBound, bound);
                    if (bound > BOUND_AT_BUDGET) overBudget++;
                    else if (age == 0) uncertifiedWithinBudget++;
                    if (age > 0) current++;
                    if (age == MATURE && observedDependencies == dependencies && bound <= BOUND_AT_BUDGET) mature++;
                }
            }

            var evidence = new Properties();
            evidence.setProperty("receiverSamples", Integer.toString(samples));
            evidence.setProperty("certified", Integer.toString(current));
            evidence.setProperty("mature", Integer.toString(mature));
            evidence.setProperty("minAge", Integer.toString(minAge > MATURE ? 0 : minAge));
            evidence.setProperty("maxAge", Integer.toString(maxAge));
            evidence.setProperty("maxBoundCode", Integer.toString(maxBound));
            evidence.setProperty("maxRepairCode", Integer.toString(maxRepair));
            evidence.setProperty("expectedDependencyMask", Integer.toString(dependencies));
            dependencyCounts.forEach((mask, count) -> evidence.setProperty("dependencyMask." + mask, count.toString()));
            evidence.setProperty("overBudgetSamples", Integer.toString(overBudget));
            evidence.setProperty("uncertifiedWithinBudgetSamples", Integer.toString(uncertifiedWithinBudget));
            String[] reasons = {"invalidBound", "unsupportedReceiver", "missingCoverage", "solverRejected",
                "publicationMismatch", "noReceiver"};
            for (int i = 0; i < reasons.length; i++) evidence.setProperty(reasons[i], Integer.toString(rejection[i]));
            try (var writer = Files.newBufferedWriter(screenshot.resolveSibling(screenshot.getFileName() + ".receivers.properties"))) {
                evidence.store(writer, "View 29 corridor receivers. Width and repair codes use eight steps per doubling relative to the error budget.");
            }
            return new ReceiverCapture(samples, mature, evidence);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private record Viewport(int width, int height, int fov, CameraType cameraType, boolean hudHidden) {}

    private record ReceiverCapture(int samples, int mature, Properties evidence) {}
}
