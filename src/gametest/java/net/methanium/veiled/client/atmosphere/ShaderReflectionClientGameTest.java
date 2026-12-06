package net.methanium.veiled.client.atmosphere;

import java.nio.FloatBuffer;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.gl.texture.InternalTextureFormat;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.targets.RenderTarget;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.system.MemoryUtil;

@SuppressWarnings("UnstableApiUsage")
public final class ShaderReflectionClientGameTest implements FabricClientGameTest {
    private static final String FIXTURE = "reflection-actor-translation";
    private static final BlockPos RECEIVER = new BlockPos(8, 102, 4);
    private static final double ACTOR_Z = 4.5;

    @Override public void runTest(ClientGameTestContext test) {
        test.runOnClient(client -> client.options.improvedTransparency().set(false));
        var options = ShaderOpticsClientGameTest.configureShader(test, FIXTURE);
        try (var singleplayer = test.worldBuilder().create()) {
            var actorId = singleplayer.getServer()
                .computeOnServer(server -> placeScene(server.getPlayerList().getPlayers().getFirst()));
            test.waitFor(client -> client.level != null && client.level.getEntity(actorId) != null
                && client.level.getBlockState(RECEIVER).is(Blocks.IRON_ORE)
                && client.levelRenderer.hasRenderedAllSections(), 600);
            ShaderOpticsClientGameTest.requireVeiledShader(test, options);
            ShaderOpticsClientGameTest.awaitTerrain(test, RECEIVER);
            ShaderOpticsClientGameTest.awaitRenderedFrames(test, 12);

            var stationary = test.computeOnClient(client -> readEvidence());
            if (stationary.actorPixels() == 0) {
                throw new AssertionError("Stationary actor reflection was not represented: " + stationary);
            }

            var moving = awaitActorHistory(test, actorId);
            test.takeScreenshot(FIXTURE);
            ShaderFixtureCapture.write(test, FIXTURE, options, Map.of("stationary", stationary, "moving", moving));
            qualifySharedHistory(test, singleplayer.getServer(), options, actorId);
        }
    }

    private static Evidence awaitActorHistory(ClientGameTestContext test, int actorId) {
        var moving = new AtomicReference<Evidence>();
        test.waitFor(client -> {
            var evidence = readEvidence();
            if (evidence.movingHistoryPixels() > 0) {
                moving.set(evidence);
                return true;
            }
            var actor = client.level.getEntity(actorId);
            if (actor == null) return false;
            double z = actor.getZ() < ACTOR_Z ? ACTOR_Z + 0.015625 : ACTOR_Z - 0.015625;
            actor.snapTo(actor.getX(), actor.getY(), z);
            return false;
        }, 200);
        return moving.get();
    }

    private static void qualifySharedHistory(ClientGameTestContext test, TestServerContext world,
            Properties reflectionOptions, int actorId) {
        var options = new Properties();
        options.putAll(reflectionOptions);
        options.setProperty("VEILED_DIRECT_LIGHT_HISTORY", "true");
        options.setProperty("DIRECT_LIGHT_SAMPLES", "2");
        ShaderOpticsClientGameTest.configureShader(test, options);
        ShaderOpticsClientGameTest.requireVeiledShader(test, options);

        var matte = RECEIVER.above();
        world.runOnServer(server -> {
            var level = server.getPlayerList().getPlayers().getFirst().level();
            for (var position : BlockPos.betweenClosed(matte.offset(0, 0, -2), matte.offset(0, 1, 2))) {
                level.setBlockAndUpdate(position, Blocks.STONE.defaultBlockState());
            }
        });
        test.waitFor(client -> client.level.getBlockState(matte).is(Blocks.STONE)
            && client.levelRenderer.hasRenderedAllSections(), 600);
        ShaderOpticsClientGameTest.awaitTerrain(test, RECEIVER, matte);
        ShaderOpticsClientGameTest.awaitRenderedFrames(test, 24);
        var moving = awaitActorHistory(test, actorId);

        int radius = test.computeOnClient(client -> {
            var target = client.gameRenderer.mainRenderTarget();
            return Math.min(target.width, target.height) / 3;
        });
        var attachments = ShaderFixturePixels.capture(test, radius, List.of(
            new ShaderFixturePixels.Attachment(26, InternalTextureFormat.RGBA32F, ShaderFixturePixels.Stage.DEFERRED),
            new ShaderFixturePixels.Attachment(28, InternalTextureFormat.RGBA16F, ShaderFixturePixels.Stage.DEFERRED)));
        var guides = attachments.get(0);
        var ages = attachments.get(1);
        int local = 0, reflection = 0;
        for (int index = 0; index < ages.size(); index++) {
            float guide = guides.get(index).red();
            float age = ages.get(index).alpha();
            if (!Float.isFinite(guide) || !Float.isFinite(age) || (guide < 0 && age > 0) || (guide >= 0 && age < 0)) {
                throw new AssertionError("Mismatched receiver family and retained age: " + guide + ", " + age);
            }
            if (age < -1) local++;
            if (age >= 1) reflection++;
        }
        test.takeScreenshot("shared-optical-history");
        ShaderFixtureCapture.write(test, "shared-optical-history", options,
            Map.of("reusedLocalPixels", local, "reflectionPixels", reflection, "movingActor", moving));
        if (local == 0 || reflection == 0) {
            throw new AssertionError("Shared attachments did not exercise both histories: " + List.of(local, reflection));
        }
    }

    private static int placeScene(ServerPlayer player) {
        var level = player.level();
        for (BlockPos pos : BlockPos.betweenClosed(0, 100, 0, 8, 105, 8)) {
            int x = pos.getX(), y = pos.getY(), z = pos.getZ();
            boolean wall = x == 0 || x == 8 || z == 0 || z == 8;
            boolean cap = y == 100 || y == 105;
            var block = x == 8 && y >= 101 && y <= 104 ? Blocks.IRON_ORE
                : wall || cap ? Blocks.STONE : Blocks.AIR;
            level.setBlockAndUpdate(pos, block.defaultBlockState());
        }
        var actor = new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, level);
        actor.getSlot(0).set(new ItemStack(Items.STONE));
        actor.setNoGravity(true);
        actor.snapTo(3.0, 102.62, ACTOR_Z);
        level.addFreshEntity(actor);

        player.setGameMode(GameType.SPECTATOR);
        player.teleportTo(level, 4.5, 101, ACTOR_Z, Set.of(), -90, 0, false);
        return actor.getId();
    }

    private static Evidence readEvidence() {
        if (!(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline pipeline)) {
            throw new AssertionError("Iris is missing the reflection render targets");
        }
        var targets = ShaderFixtureCapture.renderTargets(pipeline);
        var raw = targets.get(25);
        var guide = targets.get(26);
        var estimate = targets.get(28);
        int width = guide.getWidth() / 3, height = guide.getHeight() / 3;
        int size = width * height * 4;
        var data = MemoryUtil.memAllocFloat(size * 3);
        try {
            var initial = pipeline.getFlippedAfterPrepare();
            var current = pipeline.getFlippedAfterTranslucent();
            read(raw, initial.contains(25), width, height, data.slice(0, size));
            read(guide, current.contains(26), width, height, data.slice(size, size));
            read(estimate, current.contains(28), width, height, data.slice(2 * size, size));
            return summarize(data, size);
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    // Earlier screenshots can leave pixel pack state that misaligns multi-row reads, so the read sets its own.
    private static void read(RenderTarget target, boolean alternate, int width, int height, FloatBuffer data) {
        int texture = alternate ? target.getAltTexture() : target.getMainTexture();
        int[] names = {GL45C.GL_PACK_ROW_LENGTH, GL45C.GL_PACK_SKIP_ROWS, GL45C.GL_PACK_SKIP_PIXELS, GL45C.GL_PACK_ALIGNMENT};
        int[] previous = new int[names.length];
        for (int i = 0; i < names.length; i++) {
            previous[i] = GL45C.glGetInteger(names[i]);
            GL45C.glPixelStorei(names[i], names[i] == GL45C.GL_PACK_ALIGNMENT ? 4 : 0);
        }
        try {
            GL45C.glGetTextureSubImage(texture, 0, (target.getWidth() - width) / 2, (target.getHeight() - height) / 2,
                0, width, height, 1, GL45C.GL_RGBA, GL45C.GL_FLOAT, data);
        } finally {
            for (int i = 0; i < names.length; i++) GL45C.glPixelStorei(names[i], previous[i]);
        }
    }

    private static Evidence summarize(FloatBuffer data, int size) {
        int actor = 0, moving = 0, retained = 0;
        float maxAge = 0, maxRawRadiance = 0;
        for (int i = 0; i < size; i += 4) {
            int guide = (int) data.get(size + i);
            if (guide <= 0 || (guide & RendererContract.REFLECTION_GUIDE_ACTOR_TRANSLATION) == 0) continue;
            int flags = (int) data.get(i + 3);
            int required = RendererContract.REFLECTION_SAMPLE_COMPLETE | RendererContract.REFLECTION_HISTORY_ELIGIBLE
                | RendererContract.REFLECTION_PLANAR_VALID;
            if ((flags & required) != required) continue;
            actor++;
            if ((guide & RendererContract.REFLECTION_GUIDE_ACTOR_MOVING) == 0) continue;
            moving++;
            float age = data.get(2 * size + i + 3);
            if (age > 1.0f) retained++;
            maxAge = Math.max(maxAge, age);
            maxRawRadiance = Math.max(maxRawRadiance, Math.max(data.get(i), Math.max(data.get(i + 1), data.get(i + 2))));
        }
        return new Evidence(actor, moving, retained, maxAge, maxRawRadiance);
    }

    private record Evidence(int actorPixels, int movingPixels, int movingHistoryPixels, float maxAge, float maxRawRadiance) {}
}
