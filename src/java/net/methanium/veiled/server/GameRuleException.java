package net.methanium.veiled.server;

import java.util.List;

public final class GameRuleException extends VeiledOperationException {
    private final String code;
    private final List<String> arguments;

    public GameRuleException(String code) {
        this(code, List.of());
    }

    public GameRuleException(String code, List<String> arguments) {
        super(code);
        this.code = code;
        this.arguments = List.copyOf(arguments);
    }

    public String code() { return code; }
    public List<String> arguments() { return arguments; }
}
