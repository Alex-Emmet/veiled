package net.methanium.veiled.mixin.persistence;

import net.methanium.veiled.server.connection.*;

import java.util.Optional;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.connection.PlayerDataSafety;
import net.methanium.veiled.server.connection.PlayerPersistenceAnchor;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerList.class)
public abstract class PlayerListPlayerDataMixin {
    @Inject(method = "loadPlayerData", at = @At("RETURN"), cancellable = true)
    private void veiled$sanitizeLoadedPlayerData(NameAndId identity,
            CallbackInfoReturnable<Optional<CompoundTag>> cir) {
        Optional<CompoundTag> optional = cir.getReturnValue();
        if (optional.isEmpty()) {
            Veiled.LOGGER.debug("[LOGIN] No saved player data for {}", identity);
            return;
        }
        CompoundTag tag = optional.get();
        String dimension = tag.getString("Dimension").orElse("<missing>");
        Veiled.LOGGER.debug("[LOGIN] Loaded player data for {} with Dimension={}", identity, dimension);
        if (!PlayerDataSafety.pointsAtRuntime(tag)) return;

        PlayerList self = (PlayerList) (Object) this;
        GameManager manager = ServerRuntime.find(self.getServer());
        PlayerPersistenceAnchor anchor = manager != null
            ? net.methanium.veiled.server.connection.PlayerPersistenceAnchor.from(manager.publicLobby().recoveryLocation())
            : PlayerPersistenceAnchor.fallback(self.getServer());
        if (manager == null) {
            Veiled.LOGGER.error("Player {} referenced disposable runtime {} before Veiled GameManager initialization; using permanent fallback {}",
                identity, dimension, anchor.dimension().identifier());
        } else {
            Veiled.LOGGER.error("Persisted player {} referenced disposable runtime {}; repairing SavedPosition in memory",
                identity, dimension);
        }
        PlayerDataSafety.rewritePosition(tag, anchor);
        cir.setReturnValue(Optional.of(tag));
    }
}
