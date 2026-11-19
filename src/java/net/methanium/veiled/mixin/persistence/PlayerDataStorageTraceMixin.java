package net.methanium.veiled.mixin.persistence;

import java.util.Optional;

import net.methanium.veiled.Veiled;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerDataStorage.class)
public abstract class PlayerDataStorageTraceMixin {
    @Inject(method = "load(Lnet/minecraft/server/players/NameAndId;)Ljava/util/Optional;", at = @At("HEAD"))
    private void veiled$beforeLoad(NameAndId identity, CallbackInfoReturnable<Optional<CompoundTag>> cir) {
        Veiled.LOGGER.debug("[LOGIN] PlayerDataStorage.load BEGIN {}", identity);
    }

    @Inject(method = "load(Lnet/minecraft/server/players/NameAndId;)Ljava/util/Optional;", at = @At("RETURN"))
    private void veiled$afterLoad(NameAndId identity, CallbackInfoReturnable<Optional<CompoundTag>> cir) {
        Veiled.LOGGER.debug("[LOGIN] PlayerDataStorage.load END {} present={}", identity,
            cir.getReturnValue().isPresent());
    }
}
