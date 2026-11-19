package net.methanium.veiled.game.mechanics.event;

import net.methanium.veiled.game.mechanics.death.model.*;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.game.mechanics.death.model.DeathRecord;

public final class GameEvents {
    private GameEvents() {}

    public static List<GameEvent> forDeaths(List<DeathRecord> deaths) {
        if (deaths.isEmpty()) return List.of();
        List<GameEvent> events = new ArrayList<>(deaths.size() + 1);
        events.add(new GameEvent.DeathsFinalized(deaths));
        for (DeathRecord death : deaths) events.add(new GameEvent.PlayerDied(death));
        return List.copyOf(events);
    }
}
