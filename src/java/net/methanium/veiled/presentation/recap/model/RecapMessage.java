package net.methanium.veiled.presentation.recap.model;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Semantic text independent of the client renderer. */
public record RecapMessage(String key, List<Argument> arguments) {
    public RecapMessage {
        Objects.requireNonNull(key, "key");
        if (key.isBlank()) throw new IllegalArgumentException("Blank translation key");
        arguments = List.copyOf(arguments);
    }
    public static RecapMessage of(String key, Argument... arguments) {
        return new RecapMessage(key, List.of(arguments));
    }
    public sealed interface Argument permits Player, Role, Text, Number, Nested, Sequence, TeamRef, ArchetypeRef, TermRef {}
    public record TeamRef(net.methanium.veiled.game.content.role.definition.Team value) implements Argument { public TeamRef { Objects.requireNonNull(value); } }
    public record ArchetypeRef(net.methanium.veiled.game.content.role.definition.RoleArchetype value) implements Argument { public ArchetypeRef { Objects.requireNonNull(value); } }
    public record TermRef(String id) implements Argument { public TermRef { net.methanium.veiled.presentation.text.GameTerm.require(id); } }
    public record Player(UUID id) implements Argument { public Player { Objects.requireNonNull(id); } }
    public record Role(String id) implements Argument { public Role { Objects.requireNonNull(id); } }
    public record Text(String value) implements Argument { public Text { Objects.requireNonNull(value); } }
    public record Number(long value) implements Argument {}
    public record Nested(RecapMessage value) implements Argument { public Nested { Objects.requireNonNull(value); } }
    public record Sequence(List<RecapMessage> values) implements Argument {
        public Sequence { values = List.copyOf(values); }
    }
}
