package net.methanium.veiled.server;

import java.util.List;

public final class GameStartException extends RuntimeException {
    private final List<String> errors;

    public GameStartException(List<String> errors) {
        super(String.join("\n", errors));
        this.errors = List.copyOf(errors);
    }

    public List<String> errors() {
        return errors;
    }
}
