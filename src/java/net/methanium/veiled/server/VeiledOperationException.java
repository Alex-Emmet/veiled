package net.methanium.veiled.server;

import java.util.List;

import net.minecraft.network.chat.Component;

public class VeiledOperationException extends RuntimeException {
    private final List<Component> messages;

    public VeiledOperationException(String literal) {
        super(literal);
        this.messages = List.of(Component.literal(literal));
    }

    public VeiledOperationException(List<String> literals) {
        super(String.join("\n", literals));
        this.messages = literals.stream().<Component>map(Component::literal).toList();
    }

    private VeiledOperationException(String diagnostic, List<Component> messages) {
        super(diagnostic);
        this.messages = List.copyOf(messages);
    }

    public static VeiledOperationException translated(String key, Object... arguments) {
        return new VeiledOperationException(key, List.of(Component.translatable(key, arguments)));
    }

    public static VeiledOperationException of(String diagnostic, List<Component> messages) {
        return new VeiledOperationException(diagnostic, messages);
    }

    public List<Component> messages() {
        return messages;
    }
}
