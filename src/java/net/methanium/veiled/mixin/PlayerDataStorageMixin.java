package net.methanium.veiled.mixin;

import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.PlayerDataSafety;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerDataStorage.class)
public abstract class PlayerDataStorageMixin {
    @Inject(method = "save", at = @At("RETURN"))
    private void veiled$sanitizeRuntimeWorld(Player player, CallbackInfo callback) {
        if (!(player instanceof ServerPlayer serverPlayer)) return;
        GameManager manager = ServerRuntime.find(serverPlayer.level().getServer());
        if (manager == null) return;
        var anchor = manager.persistenceAnchorFor(serverPlayer);
        if (anchor.isEmpty()) return;
        var directory = ((PlayerDataStorageAccess) this).veiled$playerDirectory().toPath();
        try {
            PlayerDataSafety.rewriteToAnchor(directory.resolve(player.getUUID() + ".dat"), anchor.get());
        } catch (RuntimeException exception) {
            net.methanium.veiled.Veiled.LOGGER.error("Could not sanitize saved player position for {}",
                serverPlayer.getGameProfile().name(), exception);
        }
    }
}
