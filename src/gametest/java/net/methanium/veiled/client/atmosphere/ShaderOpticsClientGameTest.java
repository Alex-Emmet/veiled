package net.methanium.veiled.client.atmosphere;

import com.mojang.blaze3d.systems.RenderSystem;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.shaderpack.option.ShaderPackOptions;
import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import net.methanium.veiled.client.atmosphere.temporal.ClientTemporalFrame.TransparencyMode;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;

@SuppressWarnings("UnstableApiUsage")
public final class ShaderOpticsClientGameTest implements FabricClientGameTest {
    private static final BlockPos LIGHT = new BlockPos(2, 104, 4);
    private static final BlockPos RECEIVER = new BlockPos(7, 103, 4);
    private static final int LIGHT_SETTLE_FRAMES = 12;
    private static final Set<String> PRESENTATION_OPTIONS = Set.of("DARK_ADAPTATION", "VISUAL_PERSISTENCE", "FILM_GRAIN");

    @Override public void runTest(ClientGameTestContext test) {
        var options = new Properties();
        options.setProperty("VEILED_LPV", "true");
        options.setProperty("VEILED_DIRECT_BLOCK_LIGHTS", "true");
        configureShader(test, options);
        inShaderWorld(test, player -> {
            var level = player.level();
            for (BlockPos pos : BlockPos.betweenClosed(0, 100, 0, 8, 105, 8)) {
                boolean wall = pos.getX() == 0 || pos.getX() == 8 || pos.getZ() == 0 || pos.getZ() == 8;
                boolean floorOrCeiling = pos.getY() == 100 || pos.getY() == 105;
                level.setBlockAndUpdate(pos, (wall || floorOrCeiling ? Blocks.STONE : Blocks.AIR).defaultBlockState());
            }
            player.setGameMode(GameType.ADVENTURE);
            player.teleportTo(level, 4.5, 101, 4.5, Set.of(), -90, 0, false);
        }, world -> {
            test.waitFor(client -> client.player != null && client.level != null
                && Math.abs(client.player.getX() - 4.5) < 0.01 && client.player.getY() == 101
                && client.level.getBlockState(RECEIVER.east()).is(Blocks.STONE), 600);
            requireOptions(test, options);

            awaitLight(test, false);
            awaitRenderedFrames(test, LIGHT_SETTLE_FRAMES);
            double dark = sampleEnclosure(captureWithDiagnostics(test, "shader-enclosure-dark", options)).meanLuminance();
            double darkRepeat = sampleEnclosure(captureWithDiagnostics(test, "shader-enclosure-dark-repeat", options)).meanLuminance();

            world.runOnServer(server -> server.getPlayerList().getPlayers().getFirst().level()
                .setBlockAndUpdate(LIGHT, Blocks.GLOWSTONE.defaultBlockState()));
            awaitLight(test, true);
            requireOptions(test, options);
            awaitRenderedFrames(test, LIGHT_SETTLE_FRAMES);
            double bright = sampleEnclosure(captureWithDiagnostics(test, "shader-enclosure-lit", options)).meanLuminance();
            double brightRepeat = sampleEnclosure(captureWithDiagnostics(test, "shader-enclosure-lit-repeat", options)).meanLuminance();

            double repeatVariation = Math.max(Math.abs(dark - darkRepeat), Math.abs(bright - brightRepeat));
            if (Math.min(bright, brightRepeat) <= Math.max(dark, darkRepeat) + repeatVariation) {
                throw new AssertionError("Enclosure receiver did not brighten above repeat variation: dark=" + dark
                    + "/" + darkRepeat + ", lit=" + bright + "/" + brightRepeat);
            }
            if (Boolean.getBoolean("veiled.shader.timings")) awaitRenderedFrames(test, 120);

            options.setProperty("VEILED_RENDER_DEBUG", "26");
            configureShader(test, options);
            requireOptions(test, options);
            awaitLight(test, true);
            awaitRenderedFrames(test, LIGHT_SETTLE_FRAMES);
            var coverage = sampleEnclosure(captureWithDiagnostics(test, "shader-enclosure-direct-coverage", options));
            if (coverage.completeDirect() <= coverage.samples() / 2) {
                throw new AssertionError("Enclosure receiver lacks complete traced direct lighting: "
                    + coverage.completeDirect() + " of " + coverage.samples() + " center pixels passed debug view 26");
            }
        });
    }

    static void inShaderWorld(ClientGameTestContext test, Consumer<ServerPlayer> setup,
            Consumer<TestServerContext> fixture) {
        inShaderWorld(test, world -> {
            world.runOnServer(server -> setup.accept(server.getPlayerList().getPlayers().getFirst()));
            fixture.accept(world);
        });
    }

    static void inShaderWorld(ClientGameTestContext test, Consumer<TestServerContext> fixture) {
        try (var singleplayer = test.worldBuilder().create()) {
            test.waitFor(client -> client.player != null && client.gui.screen() == null, 600);
            fixture.accept(singleplayer.getServer());
        }
    }

    static void configureShader(ClientGameTestContext test, Properties options) {
        test.runOnClient(client -> {
            client.options.improvedTransparency().set(false);
            PRESENTATION_OPTIONS.forEach(option -> options.setProperty(option, "false"));
            Iris.queueShaderPackOptionsFromProperties(options);
            try {
                Iris.reload();
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        });
    }

    static void requireOptions(ClientGameTestContext test, Properties required) {
        test.runOnClient(client -> {
            var pack = Iris.getCurrentPack().orElseThrow(() -> new AssertionError("Iris did not load a shaderpack"));
            var effective = pack.getShaderPackOptions();
            if (!IrisApi.getInstance().isShaderPackInUse()
                    || VeiledPackIdentity.inspect(effective.getIncludes()) != VeiledPackIdentity.HOST) {
                throw new AssertionError("The Veiled host shaderpack is not active");
            }
            if (!(pack instanceof IrisShaderOptionsAccess access)) {
                throw new AssertionError("The Veiled Iris option bridge is missing");
            }
            var requested = access.veiled$requestedShaderOptions();
            if (requested == null) requested = effective;
            Map<String, String> failures = access.veiled$shaderOptionFailures();
            for (String option : required.stringPropertyNames()) {
                String expected = required.getProperty(option);
                String actualRequest = optionValue(requested, option);
                String actualEffective = optionValue(effective, option);
                if (!expected.equals(actualRequest) || !expected.equals(actualEffective)) {
                    throw new AssertionError("Shader option " + option + " expected=" + expected + ", requested=" + actualRequest
                        + ", effective=" + actualEffective + ", reason=" + failures.getOrDefault(option, "no policy reason recorded"));
                }
            }
        });
    }

    private static String optionValue(ShaderPackOptions options, String name) {
        var values = options.getOptionValues();
        if (options.getOptionSet().isBooleanOption(name)) return Boolean.toString(values.getBooleanValueOrDefault(name));
        return options.getOptionSet().getStringOptions().containsKey(name) ? values.getStringValueOrDefault(name) : null;
    }

    static Path captureWithDiagnostics(ClientGameTestContext test, String name, Properties required) {
        test.waitFor(client -> ShaderRuntimeDiagnostics.current().valid(), 1200);
        var screenshot = Path.of("screenshots", name + ".png").toAbsolutePath();
        var written = new CompletableFuture<Void>();
        var frame = test.computeOnClient(client -> {
            var before = ShaderRuntimeDiagnostics.current();
            var renderer = client.gameRenderer;
            renderer.update(DeltaTracker.ONE);
            renderer.extract(DeltaTracker.ONE, true);
            renderer.render();
            RenderSystem.getDevice().createCommandEncoder().submit();

            var rendered = ShaderRuntimeDiagnostics.current();
            if (!rendered.valid() || rendered.pipelineSerial() != before.pipelineSerial()
                    || rendered.viewSerial() <= before.viewSerial() || rendered.transparencyMode() != TransparencyMode.CLASSIC) {
                throw new AssertionError("Expected a fresh classic primary shader view for " + name
                    + ", before=" + before + ", rendered=" + rendered);
            }
            Screenshot.takeScreenshot(renderer.mainRenderTarget(), image -> {
                try (image) {
                    Files.createDirectories(screenshot.getParent());
                    image.writeToFile(screenshot);
                    written.complete(null);
                } catch (IOException | RuntimeException failure) {
                    written.completeExceptionally(failure);
                }
            });
            return rendered;
        });
        test.waitFor(client -> written.isDone(), 1200);
        written.join();

        for (String option : required.stringPropertyNames()) {
            if (!required.getProperty(option).equals(frame.effectiveOptions().get(option))) {
                throw new AssertionError("Shader option " + option + " changed before the capture of " + name + ": " + frame);
            }
        }
        if (Boolean.parseBoolean(required.getProperty("VEILED_TAA")) && !frame.taaActive()
                || Boolean.parseBoolean(required.getProperty("VEILED_REFLECTION_DENOISE")) && !frame.reflectionTargetsReady()
                || Boolean.parseBoolean(required.getProperty("VEILED_FOG_VOLUME")) && !frame.fogTargetsReady()) {
            throw new AssertionError("Required shader runtime feature is inactive for " + name + ": " + frame);
        }

        var evidence = new Properties();
        evidence.setProperty("valid", Boolean.toString(frame.valid()));
        evidence.setProperty("pipelineSerial", Long.toString(frame.pipelineSerial()));
        evidence.setProperty("viewSerial", Long.toString(frame.viewSerial()));
        evidence.setProperty("frameIndex", Integer.toString(frame.frameIndex()));
        evidence.setProperty("rendererAbi", Integer.toString(frame.rendererAbi()));
        evidence.setProperty("opticalEpoch", Integer.toString(frame.opticalEpoch()));
        evidence.setProperty("transparencyMode", frame.transparencyMode().name());
        evidence.setProperty("taaActive", Boolean.toString(frame.taaActive()));
        evidence.setProperty("reflectionTargetsReady", Boolean.toString(frame.reflectionTargetsReady()));
        evidence.setProperty("fogTargetsReady", Boolean.toString(frame.fogTargetsReady()));
        for (String option : required.stringPropertyNames()) {
            evidence.setProperty("requested." + option, required.getProperty(option));
        }
        frame.effectiveOptions().forEach((option, value) -> evidence.setProperty("effective." + option, value));
        frame.disableReasons().forEach((option, reason) -> evidence.setProperty("disabled." + option, reason));
        var sidecar = screenshot.resolveSibling(screenshot.getFileName() + ".properties");
        try (var writer = Files.newBufferedWriter(sidecar)) {
            evidence.store(writer, "Primary shader view submitted for screenshot readback");
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return screenshot;
    }

    private static void awaitLight(ClientGameTestContext test, boolean lit) {
        test.waitFor(client -> client.level != null && client.level.getBrightness(LightLayer.SKY, RECEIVER) == 0
            && (client.level.getBrightness(LightLayer.BLOCK, RECEIVER) > 0) == lit
            && client.levelRenderer.hasRenderedAllSections(), 600);
    }

    static void awaitRenderedFrames(ClientGameTestContext test, int frames) {
        int first = test.computeOnClient(client -> SystemTimeUniforms.COUNTER.getAsInt());
        test.waitFor(client -> SystemTimeUniforms.COUNTER.getAsInt() - first >= frames, 1200);
    }

    private record EnclosurePixels(double meanLuminance, int completeDirect, int samples) {}

    private static EnclosurePixels sampleEnclosure(Path screenshot) {
        try {
            var image = ImageIO.read(screenshot.toFile());
            int width = image.getWidth();
            int height = image.getHeight();
            double sum = 0;
            int count = 0;
            int completeDirect = 0;
            for (int y = height / 3; y < 2 * height / 3; y++) {
                for (int x = width / 3; x < 2 * width / 3; x++) {
                    int rgb = image.getRGB(x, y);
                    int red = (rgb >>> 16) & 255;
                    int green = (rgb >>> 8) & 255;
                    int blue = rgb & 255;
                    sum += 0.2126 * red + 0.7152 * green + 0.0722 * blue;
                    if (green > red && green > blue) completeDirect++;
                    count++;
                }
            }
            return new EnclosurePixels(sum / count, completeDirect, count);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
