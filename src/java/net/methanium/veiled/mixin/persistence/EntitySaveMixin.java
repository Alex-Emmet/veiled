package net.methanium.veiled.mixin.persistence;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.infrastructure.world.runtime.RuntimeDimensionIds;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.storage.ValueOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public abstract class EntitySaveMixin {
    @Inject(method = "saveWithoutId", at = @At("TAIL"))
    private void veiled$replaceDisposablePlayerPosition(ValueOutput output, CallbackInfo ci) {
        Object self = this;
        if (!(self instanceof ServerPlayer player)) return;
        // Runtime identity does not depend on a lease or an active session.
        if (!RuntimeDimensionIds.isRuntime(player.level())) return;
        GameManager manager = ServerRuntime.find(player.level().getServer());
        if (manager == null) {
            throw new IllegalStateException("Attempted to persist player " + player.getUUID()
                + " from disposable runtime " + player.level().dimension().identifier()
                + " without an initialized Veiled GameManager");
        }
        var anchor = net.methanium.veiled.server.connection.PlayerPersistenceAnchor.from(manager.publicLobby().recoveryLocation());
        Veiled.LOGGER.debug("Serializing runtime player {} from {} using permanent anchor {}",
            player.getGameProfile().name(), player.level().dimension().identifier(), anchor.dimension().identifier());
        anchor.writeTo(output);
    }
}
