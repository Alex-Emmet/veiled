package net.methanium.veiled.game.information;

import net.methanium.veiled.game.GameSession;

public final class GrimoireService {
    private final GameSession session;

    public GrimoireService(GameSession session) { this.session = session; }

    public InformationValue snapshot() {
        return InformationValue.grimoire(session.players().stream().map(player -> new GrimoireEntry(
            player.id(), player.role().definition().id(), player.role().definition().team().name(),
            player.role().definition().archetype().name(), player.alive(), player.statuses().stream()
                .map(status -> GrimoireMark.status(status.definition().id())).toList())).toList());
    }
}
