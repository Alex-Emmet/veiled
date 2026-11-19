package net.methanium.veiled.game.mechanics.ability.target;

public enum TargetLifeRequirement {
    ANY, LIVING, DEAD;

    public boolean allows(boolean alive) {
        return switch (this) {
            case ANY -> true;
            case LIVING -> alive;
            case DEAD -> !alive;
        };
    }
}
