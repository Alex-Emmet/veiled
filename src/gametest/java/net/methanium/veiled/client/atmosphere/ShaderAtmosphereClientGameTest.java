package net.methanium.veiled.client.atmosphere;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.irisshaders.iris.gl.texture.InternalTextureFormat;
import net.methanium.veiled.client.atmosphere.ShaderFixturePixels.Attachment;
import net.methanium.veiled.client.atmosphere.ShaderFixturePixels.Stage;
import net.minecraft.client.CloudStatus;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;

@SuppressWarnings("UnstableApiUsage")
public final class ShaderAtmosphereClientGameTest implements FabricClientGameTest {
    private static final BlockPos GLASS = new BlockPos(-1, 142, 6);
    private static final int TRANSFER_PATCH_RADIUS = 24;
    private static final Attachment CLOUD_CONTRIBUTION = new Attachment(12, InternalTextureFormat.RGBA16F, Stage.PRE_DISPLAY, false);

    @Override public void runTest(ClientGameTestContext test) {
        for (String fixture : List.of("atmosphere-endpoint", "atmosphere-prefix")) {
            var options = ShaderOpticsClientGameTest.configureShader(test, fixture);
            ShaderOpticsClientGameTest.inSingleplayerShaderWorld(test, ShaderAtmosphereClientGameTest::prepare, world -> {
                awaitFixtureTerrain(test);
                ShaderOpticsClientGameTest.requireVeiledShader(test, options);
                if ("atmosphere-prefix".equals(fixture)) ShaderOpticsClientGameTest.awaitTerrain(test, GLASS);
                ShaderOpticsClientGameTest.awaitRenderedFrames(test, 12);

                var coverage = decode(test.takeScreenshot(fixture + "-coverage"));
                if (coverage.diagnosticPixels() < coverage.sampledPixels() / 4) {
                    throw new AssertionError(fixture + " output did not contain the atmosphere diagnostic encoding: " + coverage);
                }
                if ("atmosphere-prefix".equals(fixture) && (coverage.fogCached() == 0 || coverage.ambientKnown() == 0)) {
                    throw new AssertionError("Prefix fixture did not exercise known cached fog: " + coverage);
                }
                ShaderFixtureCapture.write(test, fixture, options, Map.of("opaqueDiagnosticCoverage", coverage));
                if (Boolean.getBoolean("veiled.shader.timings")) ShaderOpticsClientGameTest.awaitRenderedFrames(test, 120);
            });
        }
        observeReferenceTransfer(test);
        var previousClouds = test.computeOnClient(client -> client.options.cloudStatus().get());
        test.runOnClient(client -> client.options.cloudStatus().set(CloudStatus.FANCY));
        try {
            observeClockBoundary(test);
        } finally {
            test.runOnClient(client -> client.options.cloudStatus().set(previousClouds));
        }
    }

    private static void observeReferenceTransfer(ClientGameTestContext test) {
        String fixture = "atmosphere-reference";
        var direct = ShaderOpticsClientGameTest.configureShader(test, fixture);
        var cached = new Properties();
        cached.putAll(direct);
        cached.setProperty("VEILED_ATMOSPHERE_REFERENCE", "false");
        ShaderOpticsClientGameTest.inSingleplayerShaderWorld(test, player -> {
            prepare(player);
            player.teleportTo(player.level(), 0.5, 141, 0.5, Set.of(), 0, 20, false);
        }, world -> {
            awaitFixtureTerrain(test);
            var reference = observeTransfer(test, fixture, direct);
            ShaderFixtureCapture.write(test, fixture, direct, Map.of("linearPixels", reference));
            ShaderOpticsClientGameTest.configureShader(test, cached);
            var reconstructed = observeTransfer(test, "atmosphere-reference-cached", cached);
            ShaderFixtureCapture.write(test, "atmosphere-reference-cached", cached, Map.of("linearPixels", reconstructed));

            var diagnostic = new Properties();
            diagnostic.putAll(cached);
            diagnostic.setProperty("VEILED_RENDER_DEBUG", "34");
            ShaderOpticsClientGameTest.configureShader(test, diagnostic);
            var coverage = observeTransfer(test, "atmosphere-reference-coverage", diagnostic);
            int cachedPixels = 0;
            float maxDifference = 0.0f;
            for (int i = 0; i < reference.size(); i++) {
                int flags = Math.round(coverage.get(i).red() * (255.0f / 8.0f));
                if ((flags & 5) != 5) continue;
                cachedPixels++;
                var a = reference.get(i);
                var b = reconstructed.get(i);
                maxDifference = Math.max(maxDifference, rgbDifference(a, b));
            }
            if (cachedPixels == 0 || !Float.isFinite(maxDifference)) {
                throw new AssertionError("Expected finite reference radiance on the known cached pixels: " + cachedPixels);
            }
            ShaderFixtureCapture.write(test, "atmosphere-reference-coverage", diagnostic, Map.of(
                "referenceCapture", fixture + ".json", "cachedCapture", "atmosphere-reference-cached.json",
                "knownCachedPixels", cachedPixels, "maxLinearRgbDifference", maxDifference, "diagnosticPixels", coverage));
        });
    }

    private static List<ShaderFixturePixels.Pixel> observeTransfer(ClientGameTestContext test, String name, Properties options) {
        ShaderOpticsClientGameTest.requireVeiledShader(test, options);
        ShaderOpticsClientGameTest.awaitTerrain(test, GLASS);
        ShaderOpticsClientGameTest.awaitRenderedFrames(test, 12);
        test.takeScreenshot(name);
        return ShaderFixturePixels.capture(test, TRANSFER_PATCH_RADIUS, List.of(ShaderFixturePixels.PRE_DISPLAY_SCENE)).getFirst();
    }

    private static void awaitFixtureTerrain(ClientGameTestContext test) {
        test.waitFor(client -> client.player.getY() == 141 && client.level.getBlockState(GLASS).is(Blocks.GLASS)
            && client.levelRenderer.hasRenderedAllSections(), 600);
    }

    private static void observeClockBoundary(ClientGameTestContext test) {
        String fixture = "atmosphere-clock";
        var options = ShaderOpticsClientGameTest.configureShader(test, fixture);
        options.setProperty("VEILED_TAA", "false");
        ShaderOpticsClientGameTest.configureShader(test, options);
        ShaderOpticsClientGameTest.inSingleplayerShaderWorld(test, player -> {
            prepare(player);
            player.teleportTo(player.level(), 0.5, 141, 0.5, Set.of(), 0, -25, false);
        }, world -> {
            test.waitFor(client -> client.levelRenderer.hasRenderedAllSections(), 600);
            ShaderOpticsClientGameTest.requireVeiledShader(test, options);
            aimAtCloudPatch(test, world);
            var preceding = observeClock(test, world, 23_998);
            var before = observeClock(test, world, 23_999);
            var repeat = observeClock(test, world, 23_999);
            var after = observeClock(test, world, 24_000);
            var following = observeClock(test, world, 24_001);
            var drifted = observeClock(test, world, 24_120);
            if (List.of(preceding, repeat, after, following, drifted).stream().anyMatch(sample -> !before.cloudEpoch().equals(sample.cloudEpoch()))) {
                throw new AssertionError("Ordinary clock steps changed the cloud shape epoch");
            }
            var sky = boundaryDifference(preceding, before, repeat, after, following, 0);
            var clouds = boundaryDifference(preceding, before, repeat, after, following, 1);
            if (sky.wrappedStep() > sky.bound() || clouds.wrappedStep() > clouds.bound()) {
                throw new AssertionError("Day boundary exceeded the adjacent rendered steps: " + Map.of("sky", sky, "clouds", clouds));
            }
            float opacityDrift = opacityDifference(after.patches().get(1), drifted.patches().get(1));
            if (!(opacityDrift > clouds.repeatVariation())) {
                throw new AssertionError("Cloud opacity remained stationary over 120 clock ticks");
            }
            ShaderFixtureCapture.write(test, fixture, options, Map.of(
                "preceding", preceding, "before", before, "repeat", repeat, "after", after, "following", following,
                "drifted", drifted, "cloudOpacityDrift", opacityDrift, "skyContinuity", sky, "cloudContinuity", clouds));
        });
    }

    private static void aimAtCloudPatch(ClientGameTestContext test, TestServerContext world) {
        setClock(test, world, 23_998);
        for (int angle = 0; angle < 360; angle += 45) {
            float yaw = angle >= 180 ? angle - 360 : angle;
            world.runOnServer(server -> {
                var viewer = server.getPlayerList().getPlayers().getFirst();
                viewer.teleportTo(viewer.level(), viewer.getX(), viewer.getY(), viewer.getZ(), Set.of(), yaw, -25, false);
            });
            test.waitFor(client -> Math.abs(client.player.getYRot() - yaw) < 0.1, 600);
            ShaderOpticsClientGameTest.awaitRenderedFrames(test, 12);
            var patch = ShaderFixturePixels.capture(test, 6, List.of(CLOUD_CONTRIBUTION)).getFirst();
            float low = 1.0f, high = 0.0f;
            for (var pixel : patch) {
                low = Math.min(low, pixel.alpha());
                high = Math.max(high, pixel.alpha());
            }
            if (high > low) return;
        }
        throw new AssertionError("No sampled sky patch contained varying cloud opacity");
    }

    private static ClockDifference boundaryDifference(ClockObservation preceding, ClockObservation before, ClockObservation repeat,
            ClockObservation after, ClockObservation following, int target) {
        var left = before.patches().get(target);
        var right = after.patches().get(target);
        float ordinary = Math.max(patchDifference(preceding.patches().get(target), left),
            patchDifference(right, following.patches().get(target)));
        float repeatVariation = patchDifference(left, repeat.patches().get(target));
        float largestValue = 0.0f;
        var zero = new ShaderFixturePixels.Pixel(0, 0, 0, 0);
        for (var patch : List.of(left, right)) {
            for (var pixel : patch) largestValue = Math.max(largestValue, pixelDifference(pixel, zero));
        }
        float halfSpacing = Math.scalb(1.0f, Math.max(-24, Math.getExponent(largestValue) - 10));
        return new ClockDifference(patchDifference(left, right), ordinary, repeatVariation, ordinary + repeatVariation + 2 * halfSpacing);
    }

    private static float patchDifference(List<ShaderFixturePixels.Pixel> first, List<ShaderFixturePixels.Pixel> second) {
        float largest = 0.0f;
        for (int i = 0; i < first.size(); i++) largest = Math.max(largest, pixelDifference(first.get(i), second.get(i)));
        return largest;
    }

    private static float opacityDifference(List<ShaderFixturePixels.Pixel> first, List<ShaderFixturePixels.Pixel> second) {
        float largest = 0.0f;
        for (int i = 0; i < first.size(); i++) largest = Math.max(largest, Math.abs(first.get(i).alpha() - second.get(i).alpha()));
        return largest;
    }

    private static float pixelDifference(ShaderFixturePixels.Pixel a, ShaderFixturePixels.Pixel b) {
        return Math.max(rgbDifference(a, b), Math.abs(a.alpha() - b.alpha()));
    }

    private static float rgbDifference(ShaderFixturePixels.Pixel a, ShaderFixturePixels.Pixel b) {
        return Math.max(Math.abs(a.red() - b.red()), Math.max(Math.abs(a.green() - b.green()), Math.abs(a.blue() - b.blue())));
    }

    private record ClockDifference(float wrappedStep, float ordinaryStep, float repeatVariation, float bound) {}

    private static ClockObservation observeClock(ClientGameTestContext test, TestServerContext world, long ticks) {
        setClock(test, world, ticks);
        ShaderOpticsClientGameTest.awaitRenderedFrames(test, 12);
        var epoch = test.computeOnClient(client -> ClientShaderHistory.cloudShapeEpoch());
        var patches = ShaderFixturePixels.capture(test, 6, List.of(ShaderFixturePixels.PRE_DISPLAY_SCENE,
            CLOUD_CONTRIBUTION,
            new Attachment(13, InternalTextureFormat.RGBA32F, Stage.PRE_DISPLAY, false)));
        for (var patch : patches) {
            for (var pixel : patch) {
                if (!Float.isFinite(pixel.red()) || !Float.isFinite(pixel.green())
                        || !Float.isFinite(pixel.blue()) || !Float.isFinite(pixel.alpha())) {
                    throw new AssertionError("Nonfinite sky, cloud transfer, or guide at clock tick " + ticks);
                }
            }
        }
        long skyGuides = patches.get(2).stream().filter(pixel -> pixel.alpha() == 1.0f && pixel.green() == 1.0f).count();
        if (skyGuides == 0) throw new AssertionError("Clock fixture sampled no valid sky guide at tick " + ticks);
        test.takeScreenshot("atmosphere-clock-" + ticks);
        return new ClockObservation(ticks, List.of(epoch.x, epoch.y), skyGuides, patches);
    }

    private static void setClock(ClientGameTestContext test, TestServerContext world, long ticks) {
        world.runOnServer(server -> {
            var level = server.getPlayerList().getPlayers().getFirst().level();
            level.clockManager().setTotalTicks(level.dimensionType().defaultClock().orElseThrow(), ticks);
        });
        test.waitFor(client -> client.level != null && client.level.clockManager()
            .getInstance(client.level.dimensionType().defaultClock().orElseThrow()).totalTicks() == ticks, 600);
    }

    private static void prepare(ServerPlayer player) {
        var level = player.level();
        var clock = level.dimensionType().defaultClock().orElseThrow();
        level.clockManager().setTotalTicks(clock, 6_000);
        level.clockManager().setPaused(clock, true);
        level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, level.getServer());

        for (BlockPos pos : BlockPos.betweenClosed(-8, 140, -3, 8, 140, 30)) {
            level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        }
        for (BlockPos pos : BlockPos.betweenClosed(-4, 141, 13, 4, 144, 13)) {
            if (Math.abs(pos.getX()) > 1 || pos.getY() == 144) {
                level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            }
        }
        for (BlockPos pos : BlockPos.betweenClosed(-4, 141, 9, -3, 144, 9)) {
            level.setBlockAndUpdate(pos, Blocks.OAK_LEAVES.defaultBlockState());
        }
        level.setBlockAndUpdate(GLASS, Blocks.GLASS.defaultBlockState());
        player.setGameMode(GameType.ADVENTURE);
        player.teleportTo(level, 0.5, 141, 0.5, Set.of(), 0, 0, false);
    }

    private static Coverage decode(Path screenshot) {
        try {
            var image = ImageIO.read(screenshot.toFile());
            int sampled = 0, diagnostic = 0, fogCached = 0, fogFallback = 0, ambientKnown = 0, cloudCached = 0, cloudFallback = 0;
            int[] fogReasons = new int[6], cloudReasons = new int[6];

            for (int y = image.getHeight() / 5; y < image.getHeight() * 3 / 4; y++) {
                for (int x = image.getWidth() / 8; x < image.getWidth() * 7 / 8; x++) {
                    sampled++;
                    int rgb = image.getRGB(x, y);
                    int red = (rgb >>> 16) & 255, green = (rgb >>> 8) & 255, blue = rgb & 255;
                    int flags = (red + 4) / 8;
                    int fog = (green + 25) / 51, cloud = (blue + 25) / 51;
                    if (flags > 31 || Math.abs(red - 8 * flags) > 1
                            || Math.abs(green - 51 * fog) > 1 || Math.abs(blue - 51 * cloud) > 1
                            || Integer.bitCount(flags & 3) != 1 || Integer.bitCount(flags & 24) != 1) continue;

                    diagnostic++;
                    fogReasons[fog]++;
                    cloudReasons[cloud]++;
                    fogCached += flags & 1;
                    fogFallback += (flags >>> 1) & 1;
                    ambientKnown += (flags >>> 2) & 1;
                    cloudCached += (flags >>> 3) & 1;
                    cloudFallback += (flags >>> 4) & 1;
                }
            }
            return new Coverage(sampled, diagnostic, fogCached, fogFallback, ambientKnown, cloudCached, cloudFallback, fogReasons, cloudReasons);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private record Coverage(int sampledPixels, int diagnosticPixels, int fogCached, int fogFallback, int ambientKnown,
            int cloudCached, int cloudFallback, int[] fogReasons, int[] cloudReasons) {}

    private record ClockObservation(long ticks, List<Float> cloudEpoch, long skyGuides,
            List<List<ShaderFixturePixels.Pixel>> patches) {}
}
