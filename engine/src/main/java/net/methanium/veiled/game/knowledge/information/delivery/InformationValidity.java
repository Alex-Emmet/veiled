package net.methanium.veiled.game.knowledge.information.delivery;

import net.methanium.veiled.game.mechanics.death.life.*;

import net.methanium.veiled.game.mechanics.death.life.LifeBoundary;

public sealed interface InformationValidity {
    record Always() implements InformationValidity {}
    record SameLivingLife(LifeBoundary boundary) implements InformationValidity {
        public SameLivingLife { java.util.Objects.requireNonNull(boundary, "boundary"); }
    }
}
