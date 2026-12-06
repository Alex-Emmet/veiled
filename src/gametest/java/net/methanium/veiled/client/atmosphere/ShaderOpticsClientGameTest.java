package net.methanium.veiled.client.atmosphere;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.targets.RenderTargets;
import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import net.methanium.veiled.client.atmosphere.scene.IrisOpticalScene;
import net.methanium.veiled.TestServerProperties;
import net.methanium.veiled.network.atmosphere.ShaderAtmospherePayload;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.system.MemoryStack;

@SuppressWarnings("UnstableApiUsage")
public final class ShaderOpticsClientGameTest implements FabricClientGameTest {
    private static final BlockPos LIGHT = new BlockPos(2, 104, 4);
    private static final BlockPos RECEIVER = new BlockPos(7, 103, 4);
    private static final BlockPos ADDITIVE_LIGHT_A = new BlockPos(4, 103, 3);
    private static final BlockPos ADDITIVE_LIGHT_B = new BlockPos(5, 102, 5);
    private static final BlockPos ADDITIVE_BLOCKER = new BlockPos(5, 102, 3);
    private static final int LIGHT_SETTLE_FRAMES = 12;
    @Override public void runTest(ClientGameTestContext test) {
        enclosure(test, "enclosure-baseline", false);
        enclosure(test, "enclosure-traced", true);
        enclosureAdditivity(test);
    }

    private static void enclosure(ClientGameTestContext test, String fixture, boolean traced) {
        inEnclosure(test, fixture, (world, options) -> {
            if (!traced) requireRuntimeAtmosphere(test, world, options);

            awaitLight(test, false);
            if (traced) awaitTerrain(test, LIGHT, RECEIVER);
            awaitRenderedFrames(test, LIGHT_SETTLE_FRAMES);
            double dark = luminance(test.takeScreenshot(fixture + "-dark"));
            double darkRepeat = luminance(test.takeScreenshot(fixture + "-dark-repeat"));

            world.runOnServer(server -> server.getPlayerList().getPlayers().getFirst().level()
                .setBlockAndUpdate(LIGHT, Blocks.GLOWSTONE.defaultBlockState()));
            awaitLight(test, true);
            if (traced) awaitTerrain(test, LIGHT, RECEIVER);
            requireVeiledShader(test, options);
            awaitRenderedFrames(test, LIGHT_SETTLE_FRAMES);
            double bright = luminance(test.takeScreenshot(fixture + "-lit"));
            double brightRepeat = luminance(test.takeScreenshot(fixture + "-lit-repeat"));

            double repeatVariation = Math.max(Math.abs(dark - darkRepeat), Math.abs(bright - brightRepeat));
            if (Math.min(bright, brightRepeat) <= Math.max(dark, darkRepeat) + repeatVariation) {
                throw new AssertionError("Enclosure receiver did not brighten above repeat variation: dark=" + dark
                    + "/" + darkRepeat + ", lit=" + bright + "/" + brightRepeat);
            }
            ShaderFixtureCapture.write(test, fixture, options);
            if (Boolean.getBoolean("veiled.shader.timings")) awaitRenderedFrames(test, 120);
            if (traced) verifyTerrainReuse(test, world, options, Math.min(bright, brightRepeat));
        });
    }

    private static void verifyTerrainReuse(ClientGameTestContext test, TestDedicatedServerContext world,
            Properties options, double litLuminance) {
        long before = test.computeOnClient(client -> IrisOpticalScene.restoredTerrainTiles(client.level));
        var remoteFloor = new BlockPos(34, 100, 4);
        moveAfterTerrainChange(world, remoteFloor, Blocks.STONE.defaultBlockState(), 34.5);
        test.waitFor(client -> Math.abs(client.player.getX() - 34.5) < 0.01, 600);
        awaitTerrain(test, remoteFloor);

        moveAfterTerrainChange(world, LIGHT, Blocks.AIR.defaultBlockState(), 4.5);
        test.waitFor(client -> Math.abs(client.player.getX() - 4.5) < 0.01 && client.level.getBlockState(LIGHT).isAir(), 600);
        awaitLight(test, false);
        awaitTerrain(test, LIGHT, RECEIVER);
        test.waitFor(client -> IrisOpticalScene.casterIndependentTerrain(), 600);
        awaitRenderedFrames(test, LIGHT_SETTLE_FRAMES);
        long restored = test.computeOnClient(client -> IrisOpticalScene.restoredTerrainTiles(client.level)) - before;
        double updated = luminance(test.takeScreenshot("enclosure-traced-cache-updated"));
        if (restored <= 0 || updated >= litLuminance) {
            throw new AssertionError("Expected current optical terrain after cache reuse, restored=" + restored
                + ", updated=" + updated + ", previously lit=" + litLuminance);
        }
        moveAfterTerrainChange(world, LIGHT, Blocks.GLASS.defaultBlockState(), 4.5);
        test.waitFor(client -> client.level.getBlockState(LIGHT).is(Blocks.GLASS), 600);
        awaitTerrain(test, LIGHT);
        test.waitFor(client -> !IrisOpticalScene.casterIndependentTerrain(), 600);
        ShaderFixtureCapture.write(test, "enclosure-terrain-cache", options, Map.of(
            "restoredTiles", restored, "afterLightRemoval", updated, "previouslyLit", litLuminance,
            "casterIndependentOpaqueCapture", true, "casterIndependentWithGlass", false));
    }

    private static void moveAfterTerrainChange(TestDedicatedServerContext world, BlockPos position, BlockState state, double x) {
        world.runOnServer(server -> {
            var player = server.getPlayerList().getPlayers().getFirst();
            player.level().setBlockAndUpdate(position, state);
            player.teleportTo(player.level(), x, 101, 4.5, Set.of(), -90, 0, false);
        });
    }

    private static void makeEnclosure(ServerPlayer player) {
        var level = player.level();
        for (BlockPos pos : BlockPos.betweenClosed(0, 100, 0, 8, 105, 8)) {
            boolean wall = pos.getX() == 0 || pos.getX() == 8 || pos.getZ() == 0 || pos.getZ() == 8;
            boolean floorOrCeiling = pos.getY() == 100 || pos.getY() == 105;
            level.setBlockAndUpdate(pos, (wall || floorOrCeiling ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        }
        player.setGameMode(GameType.ADVENTURE);
        player.teleportTo(level, 4.5, 101, 4.5, Set.of(), -90, 0, false);
    }

    private static void enclosureAdditivity(ClientGameTestContext test) {
        String fixture = "enclosure-additivity";
        inEnclosure(test, fixture, (world, options) -> {
            var irradiance = sampleAdditivityStates(test, world);
            setAdditivityBlocker(test, world, true);
            var shadowed = readLinearCenter(test);
            test.takeScreenshot(fixture + "-shadowed");
            setAdditivityBlocker(test, world, false);
            var checks = new Properties();
            checks.putAll(options);
            checks.setProperty("VEILED_RENDER_DEBUG", "26");
            configureShader(test, checks);
            requireVeiledShader(test, checks);
            var completeness = sampleAdditivityStates(test, world);
            setAdditivityBlocker(test, world, true);
            var allStatuses = new ArrayList<>(completeness);
            allStatuses.add(readLinearCenter(test));
            for (var status : allStatuses) {
                if (!(status.get(0) < 0.2f && status.get(1) > 0.7f && status.get(2) < 0.3f)) {
                    throw new AssertionError("The direct receiver had incomplete source or visibility evidence: " + allStatuses);
                }
            }
            for (int channel = 0; channel < 3; channel++) {
                float dark = irradiance.get(0).get(channel);
                float first = irradiance.get(1).get(channel);
                float second = irradiance.get(2).get(channel);
                float expected = first + second;
                float observed = irradiance.get(3).get(channel);
                // Allow independent rounding in the three RGBA16F stores and FP32 accumulation.
                float tolerance = 0.002f * expected + 2e-7f;
                if (!(dark == 0.0f && first > 0.001f && second > 0.001f && Math.abs(observed - expected) <= tolerance)) {
                    throw new AssertionError("Direct receiver irradiance did not add in channel " + channel + ": " + irradiance);
                }
                if (Math.abs(shadowed.get(channel) - second) > tolerance) {
                    throw new AssertionError("Blocking one of two lights changed the other light's contribution: "
                        + shadowed + ", expected " + irradiance.get(2));
                }
            }
            ShaderFixtureCapture.write(test, fixture, checks, Map.of(
                "linearDirectRgb", irradiance, "shadowedRgb", shadowed, "completenessRgb", allStatuses,
                "lightOrder", List.of("dark", "first", "second", "combined"), "lightingOptions", options));
        });
    }

    private static void setAdditivityBlocker(ClientGameTestContext test, TestDedicatedServerContext world, boolean present) {
        var state = (present ? Blocks.STONE : Blocks.AIR).defaultBlockState();
        world.runOnServer(server -> {
            var level = server.getPlayerList().getPlayers().getFirst().level();
            level.setBlockAndUpdate(ADDITIVE_BLOCKER, state);
            level.setBlockAndUpdate(ADDITIVE_BLOCKER.above(), state);
        });
        test.waitFor(client -> client.level.getBlockState(ADDITIVE_BLOCKER) == state
            && client.level.getBlockState(ADDITIVE_BLOCKER.above()) == state, 600);
        awaitTerrain(test, ADDITIVE_BLOCKER, ADDITIVE_BLOCKER.above(), ADDITIVE_LIGHT_A, ADDITIVE_LIGHT_B, RECEIVER.east());
        awaitRenderedFrames(test, LIGHT_SETTLE_FRAMES);
    }

    private static void inEnclosure(ClientGameTestContext test, String fixture,
            BiConsumer<TestDedicatedServerContext, Properties> run) {
        var options = configureShader(test, fixture);
        inShaderWorld(test, ShaderOpticsClientGameTest::makeEnclosure, world -> {
            test.waitFor(client -> Math.abs(client.player.getX() - 4.5) < 0.01 && client.player.getY() == 101
                && client.level.getBlockState(RECEIVER.east()).is(Blocks.STONE), 600);
            requireVeiledShader(test, options);
            run.accept(world, options);
        });
    }

    private static List<List<Float>> sampleAdditivityStates(ClientGameTestContext test, TestDedicatedServerContext world) {
        var samples = new ArrayList<List<Float>>(4);
        for (int mask = 0; mask < 4; mask++) {
            boolean first = (mask & 1) != 0;
            boolean second = (mask & 2) != 0;
            world.runOnServer(server -> {
                var level = server.getPlayerList().getPlayers().getFirst().level();
                level.setBlockAndUpdate(ADDITIVE_LIGHT_A, (first ? Blocks.GLOWSTONE : Blocks.AIR).defaultBlockState());
                level.setBlockAndUpdate(ADDITIVE_LIGHT_B, (second ? Blocks.GLOWSTONE : Blocks.AIR).defaultBlockState());
            });
            test.waitFor(client -> client.level.getBlockState(ADDITIVE_LIGHT_A).is(Blocks.GLOWSTONE) == first
                && client.level.getBlockState(ADDITIVE_LIGHT_B).is(Blocks.GLOWSTONE) == second, 600);
            awaitTerrain(test, ADDITIVE_LIGHT_A, ADDITIVE_LIGHT_B, RECEIVER.east());
            awaitRenderedFrames(test, LIGHT_SETTLE_FRAMES);
            samples.add(readLinearCenter(test));
        }
        return samples;
    }

    static List<Float> readLinearCenter(ClientGameTestContext test) {
        return readLinearPatch(test, 0).getFirst();
    }

    // Reads the (2 * radius + 1)² pixels around the screen centre, row by row.
    static List<List<Float>> readLinearPatch(ClientGameTestContext test, int radius) {
        return test.computeOnClient(client -> {
            if (!(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline pipeline)) {
                throw new AssertionError("Iris is missing the linear geometry render target");
            }
            try (var stack = MemoryStack.stackPush()) {
                var field = IrisRenderingPipeline.class.getDeclaredField("renderTargets");
                field.setAccessible(true);
                var target = ((RenderTargets) field.get(pipeline)).get(0);
                int texture = pipeline.getFlippedAfterPrepare().contains(0) ? target.getAltTexture() : target.getMainTexture();
                // Single-pixel reads stay independent of the client's pixel pack state.
                var pixel = stack.mallocFloat(4);
                var patch = new ArrayList<List<Float>>();
                for (int y = -radius; y <= radius; y++) {
                    for (int x = -radius; x <= radius; x++) {
                        GL45C.glGetTextureSubImage(texture, 0, target.getWidth() / 2 + x, target.getHeight() / 2 + y, 0, 1, 1, 1,
                            GL45C.GL_RGBA, GL45C.GL_FLOAT, pixel);
                        patch.add(List.of(pixel.get(0), pixel.get(1), pixel.get(2)));
                    }
                }
                return patch;
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError("Cannot read the qualified Iris render target", failure);
            }
        });
    }

    static void inShaderWorld(ClientGameTestContext test, Consumer<ServerPlayer> setup,
            Consumer<TestDedicatedServerContext> fixture) {
        var properties = TestServerProperties.ephemeralPort();
        properties.setProperty("max-tick-time", "-1");
        try (var world = test.worldBuilder().createServer(properties); var connection = world.connect()) {
            test.waitFor(client -> client.player != null && client.gui.screen() == null, 600);
            world.runOnServer(server -> setup.accept(server.getPlayerList().getPlayers().getFirst()));
            fixture.accept(world);
        }
    }

    static void inSingleplayerShaderWorld(ClientGameTestContext test, Consumer<ServerPlayer> setup,
            Consumer<TestServerContext> fixture) {
        try (var singleplayer = test.worldBuilder().create()) {
            test.waitFor(client -> client.player != null && client.gui.screen() == null, 600);
            var world = singleplayer.getServer();
            world.runOnServer(server -> setup.accept(server.getPlayerList().getPlayers().getFirst()));
            fixture.accept(world);
        }
    }

    static Properties configureShader(ClientGameTestContext test, String fixture) {
        var options = new Properties();
        try (var source = ShaderOpticsClientGameTest.class.getResourceAsStream("/veiled-shader-fixtures/" + fixture + ".properties")) {
            if (source == null) throw new AssertionError("Missing generated shader fixture " + fixture);
            options.load(source);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        configureShader(test, options);
        return options;
    }

    static void configureShader(ClientGameTestContext test, Properties options) {
        test.runOnClient(client -> {
            Iris.clearShaderPackOptionQueue();
            Iris.queueShaderPackOptionsFromProperties(options);
            reloadIris();
        });
    }

    static void reloadIris() {
        try {
            Iris.reload();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    static void requireVeiledShader(ClientGameTestContext test, Properties expected) {
        test.runOnClient(client -> effectiveOptions(expected));
    }

    static Map<String, String> effectiveOptions(Properties expected) {
        var pack = Iris.getCurrentPack().orElseThrow(() -> new AssertionError("Iris did not load a shaderpack"));
        if (!IrisApi.getInstance().isShaderPackInUse()
                || VeiledPackIdentity.inspect(pack.getShaderPackOptions().getIncludes()) != VeiledPackIdentity.HOST) {
            throw new AssertionError("The Veiled host shaderpack is not active");
        }
        var options = pack.getShaderPackOptions();
        var effective = options.getOptionValues();
        var schema = options.getOptionSet();
        var verified = new TreeMap<String, String>();
        for (String option : expected.stringPropertyNames()) {
            String actual = null;
            if (schema.isBooleanOption(option)) {
                actual = Boolean.toString(effective.getBooleanValueOrDefault(option));
            } else if (schema.getStringOptions().containsKey(option)) {
                actual = effective.getStringValueOrDefault(option);
            }
            String requested = expected.getProperty(option);
            if (!requested.equals(actual)) {
                throw new AssertionError("Shader option " + option + ": requested " + requested + ", effective " + actual);
            }
            verified.put(option, actual);
        }
        return verified;
    }

    private static void awaitLight(ClientGameTestContext test, boolean lit) {
        test.waitFor(client -> client.level.getBrightness(LightLayer.SKY, RECEIVER) == 0
            && (client.level.getBrightness(LightLayer.BLOCK, RECEIVER) > 0) == lit
            && client.levelRenderer.hasRenderedAllSections(), 600);
    }

    static void awaitTerrain(ClientGameTestContext test, BlockPos... positions) {
        test.waitFor(client -> IrisOpticalScene.terrainPublished(client.level, positions), 600);
    }

    private static void requireRuntimeAtmosphere(ClientGameTestContext test, TestDedicatedServerContext world, Properties options) {
        var pipeline = test.computeOnClient(client -> Iris.getPipelineManager().getPipelineNullable());
        var history = test.computeOnClient(client -> ClientShaderHistory.uniform());
        long revision = RendererReloadDiagnostics.revision();

        world.runOnServer(server -> new ShaderAtmospherePayload(0, 0, 2)
            .sendTo(server.getPlayerList().getPlayers().getFirst()));
        test.waitFor(client -> ClientShaderAtmosphere.cloudScale() == 2, 200);
        test.runOnClient(client -> {
            var value = ClientShaderAtmosphere.uniform();
            if (value.x != 1 || value.y != 1 || history.equals(ClientShaderHistory.uniform())
                    || pipeline != Iris.getPipelineManager().getPipelineNullable()
                    || revision != RendererReloadDiagnostics.revision()) {
                throw new AssertionError("Server atmosphere must update runtime uniforms and histories within the active pipeline");
            }
        });
        requireVeiledShader(test, options);
        world.runOnServer(server -> ShaderAtmospherePayload.DEFAULT.sendTo(server.getPlayerList().getPlayers().getFirst()));
        test.waitFor(client -> ClientShaderAtmosphere.cloudScale() == 0, 200);
    }

    static void awaitRenderedFrames(ClientGameTestContext test, int frames) {
        int first = test.computeOnClient(client -> SystemTimeUniforms.COUNTER.getAsInt());
        test.waitFor(client -> SystemTimeUniforms.COUNTER.getAsInt() - first >= frames, 1200);
    }

    private static double luminance(Path screenshot) {
        try {
            var image = ImageIO.read(screenshot.toFile());
            int width = image.getWidth();
            int height = image.getHeight();
            int crosshairExclusion = Math.max(1, width / 30);
            double sum = 0;
            int count = 0;
            for (int y = height / 3; y < 2 * height / 3; y++) {
                for (int x = width / 3; x < 2 * width / 3; x++) {
                    if (Math.abs(x - width / 2) < crosshairExclusion) continue;
                    int rgb = image.getRGB(x, y);
                    sum += 0.2126 * ((rgb >>> 16) & 255) + 0.7152 * ((rgb >>> 8) & 255) + 0.0722 * (rgb & 255);
                    count++;
                }
            }
            return sum / count;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
