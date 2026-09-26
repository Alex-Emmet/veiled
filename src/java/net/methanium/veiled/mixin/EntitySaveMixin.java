package net.methanium.veiled.mixin;

import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.PlayerPersistenceAnchor;
import net.methanium.veiled.server.ServerRuntime;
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
        GameManager manager = ServerRuntime.find(player.level().getServer());
        if (manager == null) return;
        java.util.Optional<PlayerPersistenceAnchor> anchor = manager.persistenceAnchorFor(player);
        anchor.ifPresent(value -> value.writeTo(output));
    }
}
