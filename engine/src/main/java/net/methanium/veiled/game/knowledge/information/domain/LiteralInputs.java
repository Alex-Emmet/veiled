package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

public record LiteralInputs(List<InformationValue> values) implements DomainInputs {
    public LiteralInputs {
        values = List.copyOf(values);
    }

    @Override
    public ExactWork<List<InformationValue>> beginEnumeration() {
        return ExactWork.completed(values);
    }
}
