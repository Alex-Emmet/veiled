package net.methanium.veiled.server.match;

import net.methanium.veiled.server.*;

import net.methanium.veiled.server.match.*;

import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.config.model.LocatorBarMode;
import net.methanium.veiled.network.payload.gameplay.spatial.LocatorPresentationPayload;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.level.gamerules.GameRules;

public final class LocatorBarGameTests {
    @GameTest public void presentationCodecPreservesAllModes(GameTestHelper helper) {
        for (var mode : LocatorBarMode.values()) {
            var original = new LocatorPresentationPayload(UUID.randomUUID(), mode, 375.5);
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
            try {
                LocatorPresentationPayload.CODEC.encode(buffer, original);
                helper.assertTrue(original.equals(LocatorPresentationPayload.CODEC.decode(buffer)), "Locator snapshot must round trip");
                helper.assertTrue(buffer.readableBytes() == 0, "Codec must consume the entire snapshot");
            } finally { buffer.release(); }
        }
        helper.succeed();
    }

    @GameTest public void gameruleRestoresBothPossiblePriorValues(GameTestHelper helper) {
        var level = helper.getLevel();
        var rules = level.getGameRules();
        boolean original = rules.get(GameRules.LOCATOR_BAR);
        var policy = new MatchLocatorPolicy();
        try {
            for (boolean previous : new boolean[] { false, true }) {
                for (var mode : LocatorBarMode.values()) {
                    rules.set(GameRules.LOCATOR_BAR, previous, level.getServer());
                    policy.prepare(level, mode);
                    helper.assertTrue(rules.get(GameRules.LOCATOR_BAR) == mode.enabled(), "Server waypoint rule must follow the match mode");
                    policy.restore(level);
                    policy.restore(level);
                    helper.assertTrue(rules.get(GameRules.LOCATOR_BAR) == previous, "Cleanup must restore the actual prior value");
                }
            }
        } finally {
            policy.restore();
            rules.set(GameRules.LOCATOR_BAR, original, level.getServer());
        }
        helper.succeed();
    }
}
