package net.methanium.veiled.server;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;

@SuppressWarnings("UnstableApiUsage")
public final class PlayerDataRecoveryClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try {
            TestWorldSave save;
            UUID playerId;
            try (TestSingleplayerContext world = context.worldBuilder().create()) {
                playerId = context.computeOnClient(client -> {
                    if (client.player == null) throw new AssertionError("Client player was not created");
                    return client.player.getUUID();
                });
                save = world.getWorldSave();
            }

            Path playerFile = save.getSaveDirectory().resolve("playerdata").resolve(playerId + ".dat");
            if (!Files.isRegularFile(playerFile)) throw new AssertionError("Expected player data file " + playerFile);
            CompoundTag tag = NbtIo.readCompressed(playerFile, NbtAccounter.unlimitedHeap());
            tag.putString("Dimension", "veiled:runtime/stale_login_test");
            tag.putString("VeiledRecoverySentinel", "preserve-me");
            NbtIo.writeCompressed(tag, playerFile);

            try (TestSingleplayerContext reopened = save.open()) {
                UUID reopenedId = context.computeOnClient(client -> {
                    if (client.player == null) throw new AssertionError("Client did not rejoin repaired world");
                    return client.player.getUUID();
                });
                if (!Objects.equals(playerId, reopenedId)) {
                    throw new AssertionError("Reopened world used a different player identity");
                }
                reopened.getServer().runOnServer(server -> {
                    var player = server.getPlayerList().getPlayer(playerId);
                    if (player == null) throw new AssertionError("Server player was not admitted after repair");
                    var identifier = player.level().dimension().identifier();
                    if (identifier.getNamespace().equals("veiled") && identifier.getPath().startsWith("runtime/")) {
                        throw new AssertionError("Player rejoined stale runtime dimension " + identifier);
                    }
                });
                Path backup = playerFile.resolveSibling(playerFile.getFileName() + ".pre-veiled-repair");
                if (!Files.exists(backup)) throw new AssertionError("Startup repair did not create a player-data backup");
            }
        } catch (Exception exception) {
            throw new IllegalStateException("Player-data recovery GameTest failed", exception);
        }
    }
}
