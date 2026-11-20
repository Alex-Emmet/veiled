package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;

public record LiteralInputs(List<InformationValue> values) implements DomainInputs {
    public LiteralInputs {
        values = List.copyOf(values);
    }

    @Override
    public List<InformationValue> enumerate() {
        return values;
    }
}
