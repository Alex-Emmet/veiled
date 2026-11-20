package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;

public sealed interface DomainInputs permits LiteralInputs, LookoutInputs {
    List<InformationValue> enumerate();
}
