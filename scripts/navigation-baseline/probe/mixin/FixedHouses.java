package net.methanium.veiled.baseline.mixin;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.content.setup.MatchSetupService;
import net.methanium.veiled.game.session.state.GameSession;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Replaces the shuffled house order, so every match uses the same destinations. */
@Mixin(MatchSetupService.class)
abstract class FixedHouses {
    @Shadow @Final private GameSession session;

    @Inject(method = "initialize", at = @At("TAIL"))
    private void veiled$assignHouses(RoleRoster roster, CallbackInfo callback) throws IOException {
        var file = FabricLoader.getInstance().getGameDir().resolve("baseline/houses.json");
        var houses = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        for (var player : session.players()) player.setSeatIndex(houses.get(session.playerName(player.id())).getAsInt());
    }
}
