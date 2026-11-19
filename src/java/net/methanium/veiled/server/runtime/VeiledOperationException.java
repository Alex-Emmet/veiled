package net.methanium.veiled.server.runtime;

import net.methanium.veiled.server.*;

import java.util.List;
import java.util.Arrays;
import java.util.Optional;

import net.minecraft.network.chat.Component;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.server.diagnostic.DiagnosticIssue;

public class VeiledOperationException extends RuntimeException {
    private final List<Component> messages;
    private final String translationKey;
    private final List<String> translationArguments;
    private final List<DiagnosticIssue> details;

    public VeiledOperationException(String literal) {
        super(literal);
        this.messages = List.of(Component.literal(literal));
        this.translationKey = null;
        this.translationArguments = List.of();
        this.details = List.of();
    }

    public VeiledOperationException(List<String> literals) {
        super(String.join("\n", literals));
        this.messages = literals.stream().<Component>map(Component::literal).toList();
        this.translationKey = null;
        this.translationArguments = List.of();
        this.details = List.of();
    }

    private VeiledOperationException(String diagnostic, List<Component> messages, String translationKey,
            List<String> translationArguments) {
        this(diagnostic, messages, translationKey, translationArguments, List.of());
    }

    private VeiledOperationException(String diagnostic, List<Component> messages, String translationKey,
            List<String> translationArguments, List<DiagnosticIssue> details) {
        super(diagnostic);
        this.messages = List.copyOf(messages);
        this.translationKey = translationKey;
        this.translationArguments = List.copyOf(translationArguments);
        this.details = List.copyOf(details);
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

    public List<DiagnosticIssue> details() { return details; }

    public static VeiledOperationException validation(String summaryKey, List<ValidationIssue> issues,
            Object... summaryArguments) {
        return new VeiledOperationException(summaryKey, List.of(Component.translatable(summaryKey, summaryArguments)),
            summaryKey, Arrays.stream(summaryArguments).map(String::valueOf).toList(),
            issues.stream().filter(issue -> issue.severity() == IssueSeverity.ERROR).map(DiagnosticIssue::from).toList());
    }
}
