package net.methanium.veiled.client.atmosphere;

import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.awaitRenderedFrames;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.configureShader;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.inEnclosure;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.requireVeiledShader;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.setAdditivityLights;

import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.stream.IntStream;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.irisshaders.iris.gl.texture.InternalTextureFormat;
import net.methanium.veiled.client.atmosphere.ShaderFixturePixels.Attachment;
import net.methanium.veiled.client.atmosphere.ShaderFixturePixels.Pixel;
import net.methanium.veiled.client.atmosphere.ShaderFixturePixels.Stage;
import net.methanium.veiled.client.atmosphere.scene.IrisOpticalScene;

@SuppressWarnings("UnstableApiUsage")
public final class ShaderLocalHistoryClientGameTest implements FabricClientGameTest {
    private static final String FIXTURE = "opaque-local-history";
    private static final int CARRIED = 27, ESTIMATE = 28;
    private static final int SETTLE_FRAMES = RendererContract.LOCAL_HISTORY_MAX_AGE * 3;
    private static final List<Attachment> SAMPLES = List.of(
        new Attachment(CARRIED, InternalTextureFormat.RGBA16F, Stage.DEFERRED),
        new Attachment(ESTIMATE, InternalTextureFormat.RGBA16F, Stage.DEFERRED),
        new Attachment(CARRIED, InternalTextureFormat.RGBA16F, Stage.OTHER_DEFERRED_SIDE));

    @Override public void runTest(ClientGameTestContext test) {
        inEnclosure(test, FIXTURE, true, (world, options) -> {
            setAdditivityLights(test, world, true, true);
            awaitCurrentHistory(test);
            ShaderFixturePixels.requireTargets(test, IntStream.rangeClosed(25, 31)
                .mapToObj(index -> new Attachment(index, index == 25 || index == ESTIMATE || index == CARRIED
                    ? InternalTextureFormat.RGBA16F : InternalTextureFormat.RGBA32F, Stage.DEFERRED)).toList());
            var reference = sample(test);
            if (reference.reducedPixels() != 0) throw new AssertionError("Reference used reduced quadrature: " + reference);
            requireLitHistory(reference);
            test.takeScreenshot(FIXTURE + "-reference");

            var reducedOptions = new Properties();
            reducedOptions.putAll(options);
            reducedOptions.setProperty("DIRECT_LIGHT_SAMPLES", "1");
            configureShader(test, reducedOptions);
            requireVeiledShader(test, reducedOptions);
            setAdditivityLights(test, world, true, true);
            awaitCurrentHistory(test);
            var reduced = sample(test);
            requireLitHistory(reduced);
            if (reduced.reducedPixels() == 0) throw new AssertionError("No lit receiver used reduced quadrature: " + reduced);
            for (int channel = 0; channel < 3; channel++) {
                double expected = reference.meanRgb().get(channel);
                double actual = reduced.meanRgb().get(channel);
                if (!(Math.abs(actual - expected) <= 0.15 * expected + 0.00005)) {
                    throw new AssertionError("Reduced reconstruction disagreed with four samples: " + List.of(reference, reduced));
                }
            }
            test.takeScreenshot(FIXTURE + "-reduced");

            setAdditivityLights(test, world, false, false);
            awaitRenderedFrames(test, 1);
            var removed = sample(test);
            if (removed.coveredPixels() == 0 || removed.meanRgb().stream().anyMatch(value -> !(value <= 0.00005))) {
                throw new AssertionError("Current receiver carried stale emitter radiance after removal: " + removed);
            }
            ShaderFixtureCapture.write(test, FIXTURE, reducedOptions, Map.of(
                "referenceOptions", options, "reference", reference, "reduced", reduced, "sourceRemoved", removed));
        });
    }

    private static void awaitCurrentHistory(ClientGameTestContext test) {
        test.waitFor(client -> IrisOpticalScene.casterIndependentTerrain(), 600);
        awaitRenderedFrames(test, SETTLE_FRAMES);
    }

    private static void requireLitHistory(Observation observation) {
        if (!(observation.age() >= 2) || observation.coveredPixels() == 0
                || observation.meanRgb().stream().noneMatch(value -> value > 0.001)) {
            throw new AssertionError("Expected a lit receiver with accumulated opaque history: " + observation);
        }
    }

    private static Observation sample(ClientGameTestContext test) {
        var attachments = ShaderFixturePixels.capture(test, 2, SAMPLES);
        var carried = attachments.get(0);
        var estimates = attachments.get(1);
        var raw = attachments.get(2);
        int covered = 0, reduced = 0;
        float age = 0.0f;
        double red = 0, green = 0, blue = 0;
        for (int pixel = 0; pixel < carried.size(); pixel++) {
            Pixel light = carried.get(pixel);
            if (!(light.alpha() > 0.5f)) continue;
            covered++;
            age = Math.max(age, estimates.get(pixel).alpha());
            if (((int) raw.get(pixel).alpha() & RendererContract.LOCAL_HISTORY_REDUCED_SAMPLES) != 0) reduced++;
            red += light.red();
            green += light.green();
            blue += light.blue();
        }
        int count = Math.max(covered, 1);
        var rgb = List.of(red / count, green / count, blue / count);
        return new Observation(age, covered, reduced, rgb);
    }

    private record Observation(float age, int coveredPixels, int reducedPixels, List<Double> meanRgb) {}
}
