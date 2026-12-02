package net.methanium.veiled.fixtures;

import java.util.Optional;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.ServerOpListEntry;

public final class OperatorElevation {
    private NameAndId identity;
    private ServerOpListEntry previous;

    public void grant(MinecraftServer server, ServerPlayer player) {
        identity = new NameAndId(player.getGameProfile());
        previous = server.getPlayerList().getOps().get(identity);
        server.getPlayerList().op(identity, Optional.of(LevelBasedPermissionSet.MODERATOR), Optional.empty());
    }

    public void restore(MinecraftServer server) {
        if (identity == null) return;
        if (previous == null) server.getPlayerList().deop(identity);
        else server.getPlayerList().op(identity, Optional.of(previous.permissions()), Optional.of(previous.getBypassesPlayerLimit()));
        identity = null;
        previous = null;
    }
}
