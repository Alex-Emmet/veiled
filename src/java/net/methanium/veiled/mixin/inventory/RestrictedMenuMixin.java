package net.methanium.veiled.mixin.inventory;

import java.util.OptionalInt;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.lobby.LobbyInteractionPolicy;
import net.methanium.veiled.server.lobby.LobbyInteractionPolicy.Action;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
public abstract class RestrictedMenuMixin {
    @Inject(method = "openMenu", at = @At("HEAD"), cancellable = true)
    private void veiled$denyWaitingMenu(MenuProvider provider, CallbackInfoReturnable<OptionalInt> cir) {
        var player = (ServerPlayer) (Object) this;
        var manager = ServerRuntime.find(player.level().getServer());
        if (manager != null && (LobbyInteractionPolicy.denies(manager, player, Action.OPEN_CONTAINER)
                || manager.privateWaitingRestricted(player))) cir.setReturnValue(OptionalInt.empty());
    }
}
