package net.methanium.veiled.client.atmosphere;

import com.google.common.hash.Hashing;
import com.google.common.io.Files;
import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.systems.RenderSystem;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.targets.RenderTargets;
import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import net.minecraft.server.packs.PackResources;

@SuppressWarnings("UnstableApiUsage")
final class ShaderFixtureCapture {
    private ShaderFixtureCapture() {}

    static RenderTargets renderTargets(IrisRenderingPipeline pipeline) {
        try {
            var field = IrisRenderingPipeline.class.getDeclaredField("renderTargets");
            field.setAccessible(true);
            return (RenderTargets) field.get(pipeline);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Cannot access the qualified Iris render targets", failure);
        }
    }

    static void write(ClientGameTestContext test, String fixture, Properties requested) {
        write(test, fixture, requested, Map.of());
    }

    static void write(ClientGameTestContext test, String fixture, Properties requested, Map<String, ?> evidence) {
        var state = test.computeOnClient(client -> {
            var device = RenderSystem.getDevice().getDeviceInfo();
            var target = client.gameRenderer.mainRenderTarget();
            var actor = client.player;
            var atmosphere = ClientShaderAtmosphere.uniform();
            float scale = ClientShaderAtmosphere.cloudScale();
            var pipeline = Iris.getPipelineManager().getPipelineNullable();
            var timings = pipeline instanceof IrisGpuTimingAccess access ? access.veiled$gpuTimings() : null;
            var runtime = new TreeMap<String, Integer>();
            var parameters = ClientRendererParameters.snapshot();
            for (var setting : RendererRuntimeSetting.values()) runtime.put(setting.name(), parameters.value(setting));
            return new Capture(
                Instant.now().toString(), Iris.getCurrentPackName(),
                ShaderOpticsClientGameTest.effectiveOptions(requested), Iris.getVersion(),
                device.backendName(), device.name(), device.driverInfo(), target.width, target.height,
                client.getResourceManager().listPacks().map(PackResources::packId).toList(),
                client.options.getEffectiveRenderDistance(), client.level.dimension().identifier().toString(),
                List.of(actor.getX(), actor.getY(), actor.getZ()), actor.getYRot(), actor.getXRot(),
                SystemTimeUniforms.COUNTER.getAsInt(), timings == null ? 0 : timings.pipeline(), ClientShaderHistory.opticalEpoch(),
                ClientShaderAtmosphere.observationGeneration(), atmosphere.x - 1, atmosphere.y - 1, scale > 0 ? scale : -1, runtime);
        });
        Path archive = Iris.getShaderpacksDirectory().resolve(state.pack());
        Path options = archive.resolveSibling(archive.getFileName() + ".txt");
        var directory = Path.of("shader-fixture-captures");
        try {
            String sha256 = Files.asByteSource(archive.toFile()).hash(Hashing.sha256()).toString();
            var savedOptions = new Properties();
            if (java.nio.file.Files.isRegularFile(options)) {
                try (var input = java.nio.file.Files.newInputStream(options)) {
                    savedOptions.load(input);
                }
            }
            java.nio.file.Files.createDirectories(directory);
            java.nio.file.Files.writeString(directory.resolve(fixture + ".json"),
                new GsonBuilder().setPrettyPrinting().create().toJson(Map.of(
                    "fixture", fixture, "packSha256", sha256, "rendererAbi", RendererContract.ABI,
                    "requestedOptions", requested, "savedPackOptions", savedOptions, "state", state, "evidence", evidence)) + "\n");
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private record Capture(String capturedAt, String pack, Map<String, String> effectiveOptions, String iris, String backend,
            String gpu, String driver, int framebufferWidth, int framebufferHeight, List<String> resourcePacks, int renderDistance,
            String dimension, List<Double> position, float yaw, float pitch, int frame, long timingPipeline, int opticalEpoch,
            long atmosphereObservation, float fogDensity, float cloudDensity, float cloudScale, Map<String, Integer> runtimeParameters) {}
}
