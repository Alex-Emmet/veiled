package net.methanium.veiled.game.mechanics.death.life;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.participant.player.GamePlayer;

public record LifeBoundary(UUID playerId, long revision) {
    public LifeBoundary { Objects.requireNonNull(playerId, "playerId"); }
    public static LifeBoundary capture(GamePlayer player) { return new LifeBoundary(player.id(), player.lifeRevision()); }
    public boolean sameLivingLife(GamePlayer player) {
        return playerId.equals(player.id()) && player.alive() && revision == player.lifeRevision();
    }
}
