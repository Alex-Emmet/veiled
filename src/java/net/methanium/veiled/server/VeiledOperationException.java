package net.methanium.veiled.server;

import java.util.List;
import java.util.Arrays;
import java.util.Optional;

import net.minecraft.network.chat.Component;

public class VeiledOperationException extends RuntimeException {
    private final List<Component> messages;
    private final String translationKey;
    private final List<String> translationArguments;

    public VeiledOperationException(String literal) {
        super(literal);
        this.messages = List.of(Component.literal(literal));
        this.translationKey = null;
        this.translationArguments = List.of();
    }

    public VeiledOperationException(List<String> literals) {
        super(String.join("\n", literals));
        this.messages = literals.stream().<Component>map(Component::literal).toList();
        this.translationKey = null;
        this.translationArguments = List.of();
    }

    private VeiledOperationException(String diagnostic, List<Component> messages, String translationKey,
            List<String> translationArguments) {
        super(diagnostic);
        this.messages = List.copyOf(messages);
        this.translationKey = translationKey;
        this.translationArguments = List.copyOf(translationArguments);
    }

    public static VeiledOperationException translated(String key, Object... arguments) {
        return translatedSummary(key, List.of(Component.translatable(key, arguments)), arguments);
    }

    public static VeiledOperationException translatedSummary(String summaryKey, List<Component> detailedMessages,
            Object... summaryArguments) {
        return new VeiledOperationException(summaryKey, detailedMessages, summaryKey,
            Arrays.stream(summaryArguments).map(String::valueOf).toList());
    }

    public List<Component> messages() {
        return messages;
    }

    public Optional<String> translationKey() { return Optional.ofNullable(translationKey); }

    public List<String> translationArguments() { return translationArguments; }
}
