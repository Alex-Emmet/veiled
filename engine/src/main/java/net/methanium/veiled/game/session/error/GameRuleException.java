package net.methanium.veiled.game.session.error;

import java.util.List;
import java.util.Objects;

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

    public static GameRuleException of(RuleErrorCode code) {
        return new GameRuleException(code.code());
    }

    public String code() { return code; }
    public List<String> arguments() { return arguments; }
}
