package net.methanium.veiled.game.session.error;

import java.util.Objects;

import java.util.List;

public final class GameRuleException extends RuntimeException {
    private final String code;
    private final List<String> arguments;

    public GameRuleException(String code) {
        this(code, List.of());
    }

    public GameRuleException(String code, List<String> arguments) {
        super(Objects.requireNonNull(code));
        this.code = code;
        this.arguments = List.copyOf(arguments);
    }

    public String code() { return code; }
    public List<String> arguments() { return arguments; }
}
