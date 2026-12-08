package net.methanium.veiled.client.atmosphere;

import static net.methanium.veiled.client.atmosphere.RendererRuntimeSetting.BLOOM_KNEE;
import static net.methanium.veiled.client.atmosphere.RendererRuntimeSetting.BLOOM_STRENGTH;
import static net.methanium.veiled.client.atmosphere.RendererRuntimeSetting.BLOOM_THRESHOLD;
import static net.methanium.veiled.client.atmosphere.RendererRuntimeSetting.SHADOW_NORMAL_BIAS_TEXELS;
import static net.methanium.veiled.client.atmosphere.RendererRuntimeSetting.UNDERWATER_FOG_STRENGTH;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.awaitRenderedFrames;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.configureShader;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.inShaderWorld;
import static net.methanium.veiled.client.atmosphere.ShaderOpticsClientGameTest.requireVeiledShader;

import com.mojang.blaze3d.platform.InputConstants;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.gui.element.ShaderPackOptionList;
import net.irisshaders.iris.gui.element.widget.LinkElementWidget;
import net.irisshaders.iris.gui.screen.ShaderPackScreen;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;

@SuppressWarnings("UnstableApiUsage")
public final class ShaderAppearanceClientGameTest implements FabricClientGameTest {
    private static final BlockPos MARKER = new BlockPos(0, 102, 14);

    @Override public void runTest(ClientGameTestContext test) {
        var options = configureShader(test, "appearance");
        inShaderWorld(test, ShaderAppearanceClientGameTest::prepare, world -> {
            test.waitFor(client -> client.player.isEyeInFluid(net.minecraft.tags.FluidTags.WATER)
                && client.level.getBlockState(MARKER).is(Blocks.SEA_LANTERN)
                && client.level.getBrightness(LightLayer.BLOCK, MARKER.north()) > 0
                && client.levelRenderer.hasRenderedAllSections() && RendererPreferencesStore.ready(), 600);
            requireVeiledShader(test, options);
            awaitRenderedFrames(test, 12);

            var pipeline = test.computeOnClient(client -> Iris.getPipelineManager().getPipelineNullable());
            if (!(pipeline instanceof IrisRenderingPipeline)) throw new AssertionError("Iris world pipeline missing");
            long revision = RendererReloadDiagnostics.revision();
            var original = test.computeOnClient(client -> ClientRendererParameters.snapshot());

            try {
                changeBloomInMenu(test, original.value(BLOOM_THRESHOLD));
                test.runOnClient(client -> {
                    var history = ClientShaderHistory.uniform();
                    var pack = Iris.getCurrentPack().orElseThrow().getShaderPackOptions().getOptionSet();
                    for (var setting : RendererRuntimeSetting.values()) {
                        if (pack.getStringOptions().containsKey(setting.name())) {
                            throw new AssertionError(setting + " is still an Iris compile option");
                        }
                    }

                    for (var setting : new RendererRuntimeSetting[]{BLOOM_KNEE, BLOOM_STRENGTH}) {
                        int next = setting.allowed().stream().filter(value -> value != original.value(setting)).findFirst().orElseThrow();
                        RendererPreferencesStore.set(setting, next);
                        if (Float.compare(ClientRendererParameters.uniform(setting), setting.encode(next)) != 0
                                || !history.equals(ClientShaderHistory.uniform())) {
                            throw new AssertionError(setting + " did not update independently of render history");
                        }
                    }
                    var biasHistory = ClientShaderHistory.uniform();
                    int oldBias = original.value(SHADOW_NORMAL_BIAS_TEXELS);
                    int bias = oldBias == 75 ? 25 : 75;
                    RendererPreferencesStore.set(SHADOW_NORMAL_BIAS_TEXELS, bias);
                    if (Float.compare(ClientRendererParameters.uniform(SHADOW_NORMAL_BIAS_TEXELS), bias / 100.0f) != 0
                            || biasHistory.equals(ClientShaderHistory.uniform())) {
                        throw new AssertionError("Shadow normal bias did not publish and invalidate retained radiance");
                    }
                    setMedium(0);
                });
                var clear = capture(test, "appearance-water-clear");
                var repeat = capture(test, "appearance-water-clear-repeat");
                test.runOnClient(client -> setMedium(200));
                var dense = capture(test, "appearance-water-dense");
                double repeatVariation = difference(clear, repeat);
                double change = difference(clear, dense);
                if (change <= Math.max(2.0, 2 * repeatVariation)) {
                    throw new AssertionError("Underwater appearance did not exceed repeat variation: " + change
                        + ", repeat=" + repeatVariation);
                }
                test.runOnClient(client -> {
                    if (Iris.getPipelineManager().getPipelineNullable() != pipeline
                            || RendererReloadDiagnostics.revision() != revision) {
                        throw new AssertionError("Appearance controls reconfigured the Iris pipeline");
                    }
                });
                ShaderFixtureCapture.write(test, "appearance", options, Map.of(
                    "underwaterMeanChannelDifference", change, "repeatMeanChannelDifference", repeatVariation));
                qualifyStructuralApply(test);
            } finally {
                test.runOnClient(client -> {
                    for (var setting : RendererRuntimeSetting.values()) {
                        RendererPreferencesStore.set(setting, original.value(setting));
                    }
                });
            }
        });
    }

    private static void changeBloomInMenu(ClientGameTestContext test, int original) {
        var iris = test.computeOnClient(client -> {
            var screen = openShaderPackScreen(client);
            press(screen, "options.iris.shaderPackSettings");
            return screen;
        });
        awaitRenderedFrames(test, 12);
        captureMenu(test, "appearance-iris-options");
        test.runOnClient(client -> {
            var options = iris.children().stream().filter(ShaderPackOptionList.class::isInstance)
                .map(ShaderPackOptionList.class::cast).findFirst().orElseThrow();
            String label = Component.translatable("screen." + RendererAppearanceScreen.IRIS_SCREEN_ID).getString();
            var link = options.children().stream().flatMap(row -> row.children().stream())
                .filter(LinkElementWidget.class::isInstance).map(LinkElementWidget.class::cast)
                .filter(widget -> widget.getCommentTitle().orElseThrow().getString().equals(label))
                .findFirst().orElseThrow();
            var bounds = link.getRectangle();
            var event = new MouseButtonEvent(bounds.left() + bounds.width() / 2.0, bounds.top() + bounds.height() / 2.0,
                new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
            iris.mouseClicked(event, false);
        });
        captureMenu(test, "appearance-settings-before");

        test.runOnClient(client -> {
            var settings = (RendererAppearanceScreen) client.gui.screen();
            var biasLabel = Component.translatable("screen.veiled.renderer.SHADOW_NORMAL_BIAS_TEXELS").getString();
            var biasSlider = settings.children().stream().filter(AbstractSliderButton.class::isInstance)
                .map(AbstractSliderButton.class::cast).filter(widget -> widget.getMessage().getString().startsWith(biasLabel))
                .findFirst().orElseThrow();
            if (!biasSlider.getMessage().getString().equals(
                    Component.translatable("screen.veiled.renderer.texels", biasLabel,
                        java.text.NumberFormat.getNumberInstance(java.util.Locale.forLanguageTag(
                            client.getLanguageManager().getSelected().replace('_', '-')))
                            .format(ClientRendererParameters.uniform(SHADOW_NORMAL_BIAS_TEXELS))).getString())) {
                throw new AssertionError("Shadow normal bias is missing its localized texel label");
            }
            var slider = settings.children().stream().filter(AbstractSliderButton.class::isInstance)
                .map(AbstractSliderButton.class::cast).findFirst().orElseThrow();
            boolean maximum = original != BLOOM_THRESHOLD.allowed().getLast();
            int desired = maximum ? BLOOM_THRESHOLD.allowed().getLast() : BLOOM_THRESHOLD.allowed().getFirst();
            int x = slider.getX() + (maximum ? slider.getWidth() - 3 : 3);
            var event = new MouseButtonEvent(x, slider.getY() + slider.getHeight() / 2.0,
                new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));

            var history = ClientShaderHistory.uniform();
            settings.mouseClicked(event, false);
            settings.mouseReleased(event);
            if (Float.compare(ClientRendererParameters.uniform(BLOOM_THRESHOLD), BLOOM_THRESHOLD.encode(desired)) != 0
                    || !history.equals(ClientShaderHistory.uniform())) {
                throw new AssertionError("Bloom threshold slider did not update independently of render history");
            }
        });
        captureMenu(test, "appearance-settings");
        test.runOnClient(client -> {
            client.gui.screen().onClose();
            iris.onClose();
        });
    }

    private static void captureMenu(ClientGameTestContext test, String name) {
        test.runOnClient(client -> client.gui.toastManager().clear());
        awaitRenderedFrames(test, 1);
        test.takeScreenshot(name);
    }

    private static ShaderPackScreen openShaderPackScreen(Minecraft client) {
        var screen = new ShaderPackScreen(null);
        client.gui.setScreen(screen);
        return screen;
    }

    private static void press(ShaderPackScreen screen, String key) {
        String label = Component.translatable(key).getString();
        var button = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
            .filter(candidate -> candidate.getMessage().getString().equals(label)).findFirst().orElseThrow();
        button.onPress(new KeyEvent(InputConstants.KEY_SPACE, 0, 0));
    }

    private static void qualifyStructuralApply(ClientGameTestContext test) {
        test.runOnClient(client -> {
            var screen = openShaderPackScreen(client);
            var queue = Iris.getShaderPackOptionQueue();
            queue.put("VEILED_FILTERED_BLOOM", "false");
            queue.put("VEILED_ROUND_SUN", "true");
            screen.applyChanges();
            if (!IrisStructuralSettings.awaitingCommit() || Iris.isFallback()) {
                throw new AssertionError("Expected Iris to stage a usable candidate before its first primary render");
            }
            ShaderOpticsClientGameTest.reloadIris();
            var reloaded = Iris.getCurrentPack().orElseThrow().getShaderPackOptions().getOptionValues();
            if (!IrisStructuralSettings.awaitingCommit() || reloaded.getBooleanValueOrDefault("VEILED_FILTERED_BLOOM")
                    || !reloaded.getBooleanValueOrDefault("VEILED_ROUND_SUN")) {
                throw new AssertionError("An ordinary reload lost the candidate before its first primary render");
            }
            screen.onClose();
        });
        test.waitFor(client -> !IrisStructuralSettings.awaitingCommit(), 600);
        test.runOnClient(client -> {
            if (Iris.getCurrentPack().orElseThrow().getShaderPackOptions().getOptionValues()
                    .getBooleanValueOrDefault("VEILED_FILTERED_BLOOM")) {
                throw new AssertionError("Iris did not retain the qualified structural settings");
            }

            var screen = openShaderPackScreen(client);
            var queue = Iris.getShaderPackOptionQueue();
            queue.put("VEILED_FILTERED_BLOOM", "true");
            IrisStructuralSettings.apply(screen, () -> {
                throw new IllegalStateException("Fixture failure before pipeline qualification");
            });
            boolean restored = !Iris.getCurrentPack().orElseThrow().getShaderPackOptions().getOptionValues()
                .getBooleanValueOrDefault("VEILED_FILTERED_BLOOM");
            if (!restored || Iris.isFallback() || !queue.isEmpty()) {
                throw new AssertionError("Iris did not restore the last applied settings with an empty reload queue");
            }
            ShaderOpticsClientGameTest.reloadIris();
            if (Iris.getCurrentPack().orElseThrow().getShaderPackOptions().getOptionValues()
                    .getBooleanValueOrDefault("VEILED_FILTERED_BLOOM")) {
                throw new AssertionError("An ordinary reload picked up the rejected shader option");
            }
            press(screen, "options.iris.apply");
            if (!IrisStructuralSettings.awaitingCommit() || !Iris.getCurrentPack().orElseThrow().getShaderPackOptions()
                    .getOptionValues().getBooleanValueOrDefault("VEILED_FILTERED_BLOOM")) {
                throw new AssertionError("Explicit Apply did not retry the rejected shader option");
            }

            Iris.resetShaderPackOptionsOnNextReload();
            screen.applyChanges();
            if (!IrisStructuralSettings.awaitingCommit() || Iris.shouldResetShaderPackOptionsOnNextReload()) {
                throw new AssertionError("Native reset with an empty option queue bypassed render qualification");
            }

            queue.put("VEILED_ROUND_MOON", "true");
            screen.applyChanges();
            var values = Iris.getCurrentPack().orElseThrow().getShaderPackOptions().getOptionValues();
            if (!IrisStructuralSettings.awaitingCommit() || values.getBooleanValueOrDefault("VEILED_ROUND_SUN")
                    || !values.getBooleanValueOrDefault("VEILED_ROUND_MOON")) {
                throw new AssertionError("A new draft did not inherit the superseded reset preview");
            }
            screen.onClose();
        });
        test.waitFor(client -> !IrisStructuralSettings.awaitingCommit(), 600);
    }

    private static void setMedium(int strength) {
        int previous = ClientRendererParameters.snapshot().value(UNDERWATER_FOG_STRENGTH);
        int optical = ClientShaderHistory.opticalEpoch();
        var history = ClientShaderHistory.uniform();
        var cloud = ClientShaderHistory.cloudShapeEpoch();
        RendererPreferencesStore.set(UNDERWATER_FOG_STRENGTH, strength);
        if (Float.compare(ClientRendererParameters.uniform(UNDERWATER_FOG_STRENGTH), strength / 100.0f) != 0
                || (previous == strength) != history.equals(ClientShaderHistory.uniform())
                || optical != ClientShaderHistory.opticalEpoch() || !cloud.equals(ClientShaderHistory.cloudShapeEpoch())) {
            throw new AssertionError("Water extinction must only invalidate render history on an accepted change");
        }
    }

    private static void prepare(ServerPlayer player) {
        var level = player.level();
        for (BlockPos pos : BlockPos.betweenClosed(-4, 100, -3, 4, 105, 14)) {
            boolean wall = Math.abs(pos.getX()) == 4 || pos.getZ() == -3 || pos.getZ() == 14;
            boolean floorOrCeiling = pos.getY() == 100 || pos.getY() == 105;
            level.setBlockAndUpdate(pos, (wall || floorOrCeiling ? Blocks.STONE : Blocks.WATER).defaultBlockState());
        }
        for (BlockPos pos : BlockPos.betweenClosed(-2, 101, 14, 2, 104, 14)) {
            level.setBlockAndUpdate(pos, Blocks.SEA_LANTERN.defaultBlockState());
        }
        player.setGameMode(GameType.CREATIVE);
        player.teleportTo(level, 0.5, 101, 0.5, Set.of(), 0, 0, false);
    }

    private static BufferedImage capture(ClientGameTestContext test, String name) {
        test.runOnClient(client -> client.particleEngine.clearParticles());
        awaitRenderedFrames(test, 2);
        Path path = test.takeScreenshot(name);
        try {
            return ImageIO.read(path.toFile());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static double difference(BufferedImage a, BufferedImage b) {
        long sum = 0;
        int count = 0;
        for (int y = a.getHeight() / 4; y < a.getHeight() * 3 / 4; y++) {
            for (int x = a.getWidth() / 4; x < a.getWidth() * 3 / 4; x++) {
                int left = a.getRGB(x, y), right = b.getRGB(x, y);
                for (int shift = 0; shift <= 16; shift += 8) {
                    sum += Math.abs(((left >>> shift) & 255) - ((right >>> shift) & 255));
                    count++;
                }
            }
        }
        return sum / (double) count;
    }
}
